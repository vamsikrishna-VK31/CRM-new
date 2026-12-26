"""Seed and verify real CRM workflows in the disposable PostgreSQL cluster."""
import http.client
import json
import os
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from decimal import Decimal
from threading import Barrier
from datetime import datetime, timezone, timedelta


def run(mode, port):
    token = None

    def request(path, payload=None, status=200, method=None):
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=15)
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        try:
            conn.request(method or ("POST" if payload is not None else "GET"), "/api" + path,
                         body=json.dumps(payload) if payload is not None else None, headers=headers)
            response = conn.getresponse()
            body = response.read()
            if response.status != status:
                raise RuntimeError(f"{path}: expected HTTP {status}, got {response.status}")
            return json.loads(body) if body and status < 400 else None
        finally:
            conn.close()

    token = request("/auth/login", {"username": "admin", "password": os.environ["CRM_ADMIN_PASSWORD"]})["token"]
    if mode == "seed-features":
        product_id = request("/products")["content"][0]["id"]
        assert not request("/shop/items")
        request(f"/admin/shop/listings/{product_id}?visible=true", method="PUT")
        admin_token, token = token, None
        request("/admin/shop/orders", status=401)
        item = request("/shop/items")[0]
        assert set(item) == {"id", "name", "price"}
        order = {"id":"1bba5740-5c72-4033-9dbc-f550a6767031", "customerName":"Synthetic Shopper",
                 "phone":"9999999999", "lines":[{"id":product_id,"quantity":2,"price":item["price"]}]}
        request("/shop/orders", {**order,"lines":[{**order["lines"][0],"price":1}]}, 409)
        for _ in range(2):
            assert request("/shop/orders",order)["id"] == order["id"]
        token = admin_token
        assert len(request("/admin/shop/orders")) == 1
        role = request("/admin/custom-roles", {"name": "Restore lead observer", "baseRole": "SALES_EXECUTIVE",
                       "permissions": {"LEADS": "READ"}}, 201)
        request("/admin/accounts", {"username": "restore.observer", "password": os.environ["CRM_REHEARSAL_ROLE_PASSWORD"],
                                    "role": "SALES_EXECUTIVE", "customRoleId": role["id"]}, 201)
        rule = request("/notifications/rules/custom", {"name": "Flag highly rated restore buyers",
                       "trigger": "NEW_CUSTOMER", "condition": "MIN_RATING", "conditionValue": "4",
                       "action": "FLAG", "enabled": True, "advanceDays": 0}, 201)
        request("/customers", {"name": "Synthetic nonmatching buyer", "rating": 2}, 201)
        customer = request("/customers", {"name": "Synthetic matching buyer", "rating": 5}, 201)
        deadline = time.monotonic() + 30
        while True:
            runs = request(f"/notifications/rules/custom/{rule['id']}/runs")["runs"]
            if runs:
                assert [r["subjectId"] for r in runs] == [customer["id"]]
                return
            if time.monotonic() >= deadline:
                raise AssertionError("The scheduled workflow did not record a matching buyer.")
            time.sleep(0.4)
    if mode == "seed":
        assert request("/orders")["totalElements"] == 0, "Expected a fresh rehearsal database"
        buyer = request("/customers", {"name": "Synthetic Restore Buyer"}, 201)["id"]
        product = request("/products", {"name": "Synthetic Restore Item", "sku": "RESTORE-1",
                          "unitPrice": 100, "unitCost": 50, "taxRate": 0, "active": True, "reorderLevel": 1,
                          "category": "Restock", "brand": "Synthetic"}, 201)["id"]
        request("/inventory/movements", {"productId": product, "warehouse": "MAIN", "direction": "IN",
                 "quantity": 3, "reference": "RESTORE-STOCK"}, 201)
        sale = request("/sales", {"customerId": buyer, "productId": product, "warehouse": "MAIN",
                       "quantity": 1, "reference": "RESTORE-SALE"}, 201)["id"]
        request("/invoices", {"saleId": sale}, 201)
        ready = Barrier(2, timeout=5)
        def post_same_receipt():
            ready.wait()
            return request(f"/sales/{sale}/payments", {"reference": "RESTORE-PAY", "amount": 40,
                           "method": "CASH"}, 201)
        with ThreadPoolExecutor(max_workers=2) as pool:
            receipts = [pool.submit(post_same_receipt) for _ in range(2)]
            left, right = [receipt.result() for receipt in receipts]
        assert left["id"] == right["id"], "Parallel retries must return the same stored receipt"
        rule = request("/notifications/rules/TASK_DUE", {"enabled": True, "advanceDays": 2, "revision": 0}, method="PUT")
        assert rule["revision"] == 1 and rule["advanceDays"] == 2
        catalog = request(f"/products/{product}")
        request(f"/products/{product}", {"sku":catalog["sku"], "name":catalog["name"], "unitPrice":120,
            "unitCost":50, "taxRate":0, "reorderLevel":1, "active":True,"version":catalog["version"],
            "category":catalog["category"], "brand":catalog["brand"]}, method="PUT")
        request("/admin/notification-sandbox", {"requestId": "8af527d3-dfe8-4278-956a-c5567d481fbd",
                "channel": "SMS", "scenario": "SUPPRESS"})
        request("/admin/payment-sandbox", {"requestId": "68db5489-b395-4f15-a7a2-0c1b96b79161",
                "scenario": "DUPLICATE_EVENT"})
    else:
        report = request("/reports/invoices")
        rows = report["rows"]
        assert len(rows) == 1, "Expected one restored invoice"
        # The invoice report schema places the paid and outstanding amounts after credits.
        assert Decimal(str(rows[0][8])) == 40 and Decimal(str(rows[0][9])) == 60, "Restored invoice amounts differ"
        filtered = request("/invoices?q=synthetic%20restore&balance=OUTSTANDING")
        assert filtered["totalElements"] == 1
        assert request("/invoices?q=%25&balance=OUTSTANDING")["totalElements"] == 0
        assert request("/invoices?balance=OVERDUE")["totalElements"] == 0
        rules = request("/notifications/rules")
        assert rules[0]["advanceDays"] == 2 and rules[0]["revision"] == 1 and rules[0]["changedBy"] == "admin"
        stored = request("/invoices")["content"][0]
        assert stored["buyerName"] == "Synthetic Restore Buyer"
        assert stored["lines"][0]["itemName"] == "Synthetic Restore Item"
        assert stored["lines"][0]["unitPrice"] == 100
        assert request("/products/lookup?code=RESTORE-1"), "Expected the restored product"
        catalog_matches = request("/products?q=restore&category=RESTOCK&brand=synthetic&stock=IN_STOCK")
        assert catalog_matches["totalElements"] == 1 and catalog_matches["content"][0]["stockQuantity"] == 2
        assert request("/products?q=%25")["totalElements"] == 0
        assert request("/products?stock=LOW_STOCK")["totalElements"] == 0
        catalog = request("/products")["content"][0]
        prices = request(f"/products/{catalog['id']}/price-history")["content"]
        assert len(prices) == 1 and prices[0]["previousPrice"] == 100 and prices[0]["newPrice"] == 120

        payment = request("/payments")["content"][0]
        day = datetime.fromisoformat(payment["recordedAt"]).astimezone(timezone(timedelta(hours=5, minutes=30))).date()
        cash = request(f"/reports/cash-receipts?from={day}&to={day}")["cashSummary"]
        assert cash["receiptCount"] == 1 and Decimal(str(cash["cashReceived"])) == 40

        assert request("/admin/notification-sandbox")["messages"][0]["status"] == "SUPPRESSED"
        assert request("/admin/payment-sandbox")["runs"][0]["status"] == "DUPLICATE_IGNORED"
        print("Restored PostgreSQL app passed login, invoice reporting, and catalog lookup.")
        if mode == "verify":
            online = request("/admin/shop/orders")
            assert len(online) == 1 and online[0]["customerName"] == "Synthetic Shopper"
            assert json.loads(online[0]["snapshot"])[0]["quantity"] == 2
            request("/admin/shop/orders/"+online[0]["id"]+"?reviewed=true", method="PUT")
            assert not request("/admin/shop/orders")
            assert len(request("/admin/shop/orders?reviewed=true")) == 1
            roles = request("/admin/custom-roles")
            assert len(roles) == 1 and roles[0]["permissions"]["LEADS"] == "READ"
            custom_rules = request("/notifications/rules/custom")
            assert len(custom_rules) == 1 and custom_rules[0]["conditionValue"] == "4"
            rule_id = custom_rules[0]["id"]
            runs = request(f"/notifications/rules/custom/{rule_id}/runs")["runs"]
            assert len(runs) == 1 and runs[0]["ruleName"] == "Flag highly rated restore buyers"
            login = request("/auth/login", {"username": "restore.observer",
                            "password": os.environ["CRM_REHEARSAL_ROLE_PASSWORD"]})
            token = login["token"]
            request("/leads")
            request("/customers", status=403)
            request("/admin/custom-roles", status=403)
            request("/leads", {"name": "Synthetic forbidden lead"}, status=403)
            print("Restored role denies undeclared reads and writes; workflow records were preserved.")


if __name__ == "__main__":
    phases = ("seed", "seed-features", "verify-base", "verify")
    if len(sys.argv) != 3 or sys.argv[1] not in phases or os.environ.get("CRM_SMOKE_DISPOSABLE") != "1":
        raise SystemExit("Run only through the local synthetic restore runner.")
    run(sys.argv[1], int(sys.argv[2]))
