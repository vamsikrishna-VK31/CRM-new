#!/usr/bin/env python3
"""Exercise a disposable, loopback-only CRM-New stack. Never run against business data."""
import base64
import hashlib
import hmac
import http.client
import json
import os
import re
import secrets
import struct
import subprocess
import time
import unicodedata
from urllib.parse import urlsplit
from datetime import datetime, timedelta, timezone

from playwright.sync_api import expect, sync_playwright


class Fixture:
    def __init__(self, origin):
        self.origin = origin
        address = urlsplit(origin)
        self.port = address.port
        self.bearer = None

    def request(self, path, payload=None, method=None, expected=200):
        # http.client deliberately does not follow redirects or use a proxy.
        with Connection(self.port) as request:
            headers = {"Content-Type": "application/json"}
            if self.bearer:
                headers["Authorization"] = "Bearer " + self.bearer
            request.request(method or ("POST" if payload is not None else "GET"), "/api" + path,
                            body=json.dumps(payload) if payload is not None else None, headers=headers)
            response = request.getresponse()
            data = response.read()
            if response.status != expected:
                raise AssertionError(f"{path} returned {response.status}; expected {expected}")
            return json.loads(data) if data and expected < 400 else None

    def login(self, username, password):
        self.bearer = self.request("/auth/login", {"username": username, "password": password})["token"]
        return self.bearer


class Connection(http.client.HTTPConnection):
    def __init__(self, port):
        super().__init__("127.0.0.1", port, timeout=12)

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.close()


def sign_in(page, origin, username, password, code=None):
    page.goto(origin + "/")
    page.get_by_label("Username", exact=True).fill(username)
    page.get_by_label("Password", exact=True).fill(password)
    if code is not None:
        page.get_by_text("Use an authenticator code", exact=True).click()
        page.get_by_label("Authenticator code", exact=True).fill(code)
    page.get_by_role("button", name="Sign in", exact=True).click()
    expect(page.get_by_role("button", name="Sign out", exact=True)).to_be_visible()


def factor(key, step):
    digest = hmac.new(base64.b32decode(key), struct.pack(">Q", step), hashlib.sha1).digest()
    pos = digest[-1] & 15
    return f"{(int.from_bytes(digest[pos:pos+4], 'big') & 0x7fffffff) % 1_000_000:06d}"


def main():
    origin = os.environ.get("CRM_SMOKE_ORIGIN", "http://127.0.0.1:8080")
    if os.environ.get("CRM_SMOKE_DISPOSABLE") != "1" or not re.fullmatch(r"http://127\.0\.0\.1:[0-9]{2,5}", origin):
        raise SystemExit("Use only an isolated disposable stack on an explicit IPv4 loopback port.")
    password = os.environ["CRM_ADMIN_PASSWORD"]
    manager_password = secrets.token_urlsafe(24)
    sales_password = secrets.token_urlsafe(24)
    nonce = secrets.token_hex(5)
    manager = "ci.manager." + nonce
    sales = "ci.sales." + nonce
    api = Fixture(origin)
    admin = api.login("admin", password)
    assert api.request("/orders", expected=200)["totalElements"] == 0, "Expected a fresh disposable database."
    api.request("/admin/accounts", {"username": manager, "password": manager_password, "role": "MANAGER"}, expected=201)
    api.request("/admin/accounts", {"username": sales, "password": sales_password, "role": "SALES_EXECUTIVE"}, expected=201)
    buyer_name = "Synthetic CRM smoke buyer శ్రీ లక్ష్మి हिन्दी"
    cust = api.request("/customers", {"name": buyer_name}, expected=201)["id"]
    product = api.request("/products", {"name": "Synthetic fixture", "sku": "SMOKE-001", "unitPrice": 100,
        "unitCost": 40, "active": True, "taxRate": 18, "reorderLevel": 1, "category": "Fixtures", "brand": "Smoke"}, expected=201)["id"]
    cfg = api.request("/orders/approval-policy")
    api.request("/orders/approval-policy", {"version": cfg["version"], "escalationThreshold": 118,
        "separateDuties": True, "multiStage": True}, method="PUT")
    api.login(sales, sales_password)
    quote = api.request("/orders", {"customerId": cust, "warehouse": "MAIN",
        "lines": [{"productId": product, "quantity": 1}]}, expected=201)["order"]
    ref = "View " + quote["reference"]
    api.bearer = admin
    api.request("/inventory/movements", {"productId": product, "warehouse": "MAIN", "direction": "IN",
        "quantity": 2, "reference": "CASH-SMOKE-STOCK"}, expected=201)
    sale = api.request("/sales", {"customerId": cust, "productId": product, "warehouse": "MAIN",
        "quantity": 1, "reference": "CASH-SMOKE-SALE"}, expected=201)["id"]
    invoice = api.request("/invoices", {"saleId": sale}, expected=201)
    api.request(f"/sales/{sale}/payments", {"reference": "CASH-SMOKE-RECEIPT", "amount": 40,
        "method": "UPI"}, expected=400)

    with sync_playwright() as p:
        opts = {"headless": True}
        if os.environ.get("CRM_SMOKE_CHROMIUM"):
            opts["executable_path"] = os.environ["CRM_SMOKE_CHROMIUM"]
        browser = p.chromium.launch(**opts)
        errors = []
        def open_page(width, height, **rest):
            page = browser.new_page(viewport={"width": width, "height": height}, **rest)
            page.on("pageerror", lambda _: errors.append("Unhandled browser error"))
            page.set_default_timeout(15000)
            return page

        api.bearer = admin
        api.request(f"/admin/shop/listings/{product}?visible=true", method="PUT")
        for width in (375, 1280):
            shopper = open_page(width, 820)
            shopper.goto(origin + "/shop/index.html")
            add = shopper.get_by_role("button", name="Add Synthetic fixture")
            add.click()
            add.click()
            expect(shopper.locator("#summary")).to_contain_text("236.00")
            assert shopper.evaluate("document.documentElement.scrollWidth <= window.innerWidth")
            shopper.get_by_label("Your name").fill(f"Shopper {width}")
            shopper.get_by_label("Phone number").fill("9999999999")
            shopper.get_by_role("button", name="Place order").click()
            expect(shopper.locator("#receipt")).to_be_visible()
            shop_ref = shopper.locator("#reference").inner_text()
            saved = next(o for o in api.request("/admin/shop/orders") if o["id"] == shop_ref)
            assert saved["customerName"] == f"Shopper {width}"
            assert json.loads(saved["snapshot"])[0]["quantity"] == 2
            shopper.close()

        salesperson = open_page(390, 850, is_mobile=True, has_touch=True)
        sign_in(salesperson, origin, sales, sales_password)
        menu = salesperson.get_by_role("button", name="Open sidebar", exact=True)
        menu.focus()
        menu.press("Enter")
        expect(salesperson.locator("#sidebar-links .nav-search input")).to_be_focused()
        salesperson.keyboard.press("Escape")
        expect(menu).to_have_attribute("aria-expanded", "false")
        expect(menu).to_be_focused()
        menu.press("Enter")
        expect(salesperson.get_by_role("link", name="Bank Reconciliation", exact=True)).to_have_count(0)
        salesperson.get_by_role("link", name="Order Pipeline", exact=True).click()
        quote_trigger = salesperson.get_by_role("button", name=ref, exact=True)
        quote_trigger.press("Enter")
        dialog = salesperson.get_by_role("dialog", name=quote["reference"], exact=True)
        expect(dialog).to_be_visible()
        expect(salesperson.get_by_role("button", name="Record initial approval", exact=True)).to_have_count(0)
        expect(dialog.locator(":focus")).to_have_count(1)
        for key in ("Shift+Tab", "Tab", "Tab"):
            salesperson.keyboard.press(key)
            expect(dialog.locator(":focus")).to_have_count(1)
        salesperson.keyboard.press("Escape")
        expect(dialog).to_have_count(0)
        expect(quote_trigger).to_be_focused()

        first = open_page(1280, 900)
        sign_in(first, origin, manager, manager_password)
        first.get_by_role("link", name="Skip to main content", exact=True).press("Enter")
        expect(first.locator("#workspace-content")).to_be_focused()
        first.get_by_role("link", name="Order Pipeline", exact=True).click()
        first.get_by_role("button", name=ref, exact=True).click()
        first.get_by_role("button", name="Record initial approval", exact=True).click()
        first.get_by_role("button", name="Confirm", exact=True).click()
        expect(first.get_by_role("button", name="Record initial approval", exact=True)).to_have_count(0)

        last = open_page(1280, 900)
        sign_in(last, origin, "admin", password)
        last.get_by_role("link", name="Order Pipeline", exact=True).click()
        last.get_by_role("button", name=ref, exact=True).click()
        last.get_by_role("button", name="Give final approval", exact=True).click()
        last.get_by_role("button", name="Confirm", exact=True).click()
        expect(last.get_by_role("button", name="Place order", exact=True)).to_be_visible()
        root = "/orders/" + str(quote["id"])
        review = api.request(root + "/approval-review")["evidence"]
        assert review["approvedBy"] == "admin" and review["initialReview"]["reviewedBy"] == manager
        last.get_by_role("button", name="Close", exact=True).click()
        last.get_by_role("link", name="Business Intelligence", exact=True).click()
        expect(last.get_by_role("heading", name="Recorded cash movement", exact=True)).to_be_visible()
        last.get_by_role("link", name="Invoices", exact=True).click()
        search = last.get_by_label("Search invoices", exact=True)
        search.fill("no invoice named this")
        last.get_by_role("button", name="Apply filters", exact=True).click()
        expect(last.get_by_text("No invoices match these filters", exact=True)).to_be_visible()
        search.fill("sYnThEtIc crM")
        last.get_by_label("Balance", exact=True).select_option("OUTSTANDING")
        last.get_by_role("button", name="Apply filters", exact=True).click()
        expect(last.get_by_role("button", name="Download PDF for " + invoice["number"], exact=True)).to_be_visible()
        invoice_button = last.get_by_role("button", name="Download PDF for " + invoice["number"], exact=True)
        with last.expect_download() as invoice_file:
            invoice_button.click()
        invoice_path = invoice_file.value.path()
        data = invoice_path.read_bytes()
        assert data.startswith(b"%PDF")
        extracted = subprocess.run(["pdftotext", str(invoice_path), "-"], check=True,
                                   capture_output=True, text=True, encoding="utf-8").stdout
        extracted = " ".join(unicodedata.normalize("NFC", extracted).split())
        for value in ("Bill to: " + buyer_name, "Item: Synthetic fixture", "Unit price: INR 100.00",
                      "Line tax: INR 18.00", "Gross total: INR 118.00"):
            assert unicodedata.normalize("NFC", value) in extracted, value
        cashier = open_page(390, 850, is_mobile=True, has_touch=True)
        sign_in(cashier, origin, "admin", password)
        cashier.get_by_role("button", name="Open sidebar", exact=True).click()
        cashier.get_by_role("link", name="Invoices", exact=True).click()
        card = cashier.get_by_role("list", name="Issued invoices", exact=True).get_by_role("listitem").first
        expect(card.get_by_role("heading", name=invoice["number"], exact=True)).to_be_visible()
        expect(card).to_contain_text("Outstanding")
        mobile_pdf = card.get_by_role("button", name="Download PDF for " + invoice["number"], exact=True)
        mobile_cash = card.get_by_role("button", name="Record cash for " + invoice["number"], exact=True)
        for button in (mobile_pdf, mobile_cash):
            button.scroll_into_view_if_needed()
            box = button.bounding_box()
            assert box is not None and box["x"] >= 0 and box["x"] + box["width"] <= 390
        with cashier.expect_download() as phone_pdf:
            mobile_pdf.click()
        assert phone_pdf.value.path().read_bytes().startswith(b"%PDF")
        mobile_cash.click()
        mobile_dialog = cashier.get_by_role("dialog", name="Record cash for " + invoice["number"], exact=True)
        expect(mobile_dialog.get_by_label("Cash received (INR)", exact=True)).to_be_focused()
        mobile_dialog.get_by_role("button", name="Cancel", exact=True).click()
        expect(mobile_cash).to_be_focused()
        cashier.close()

        cash = last.get_by_role("button", name="Record cash for " + invoice["number"], exact=True)
        cash_from = datetime.now(timezone(timedelta(hours=5, minutes=30))).date().isoformat()
        cash.click()
        dialog = last.get_by_role("dialog", name="Record cash for " + invoice["number"], exact=True)
        expect(dialog.get_by_label("Cash received (INR)", exact=True)).to_be_focused()
        dialog.get_by_label("Cash received (INR)", exact=True).fill("119")
        dialog.get_by_label("Unique receipt reference", exact=True).fill("CASH-SMOKE-RECEIPT")
        submit = dialog.get_by_role("button", name="Record cash payment", exact=True)
        expect(submit).to_be_disabled()
        dialog.get_by_label("Cash received (INR)", exact=True).fill("40")
        submit.click()
        expect(last.get_by_text("Cash payment recorded for " + invoice["number"] + ".", exact=True)).to_be_visible()
        assert api.request("/invoices/" + str(invoice["id"]))["outstanding"] == 78
        cash.click()
        dialog.get_by_label("Cash received (INR)", exact=True).fill("78")
        dialog.get_by_label("Unique receipt reference", exact=True).fill("CASH-SMOKE-FINAL")
        submit.click()
        expect(cash).to_have_count(0)
        assert api.request("/invoices/" + str(invoice["id"]))["status"] == "PAID"
        expect(last.get_by_text("No invoices match these filters", exact=True)).to_be_visible()
        last.get_by_role("button", name="Clear filters", exact=True).click()
        expect(invoice_button).to_be_visible()
        retry = {"reference": "CASH-SMOKE-FINAL", "amount": 78, "method": "CASH"}
        first_retry = api.request(f"/sales/{sale}/payments", retry, expected=201)
        second_retry = api.request(f"/sales/{sale}/payments", retry, expected=201)
        assert first_retry["id"] == second_retry["id"]
        api.request(f"/sales/{sale}/payments", {**retry, "amount": 77}, expected=409)
        assert api.request("/invoices/" + str(invoice["id"]))["paid"] == 118
        last.get_by_role("link", name="Payments", exact=True).click()
        receipt_link = last.get_by_role("button", name="Download cash receipt CASH-SMOKE-RECEIPT", exact=True)
        with last.expect_download() as cash_pdf:
            receipt_link.click()
        downloaded = cash_pdf.value
        assert re.fullmatch(r"cash-receipt-[0-9]+\.pdf", downloaded.suggested_filename)
        assert downloaded.path().read_bytes().startswith(b"%PDF")
        receipt_id = downloaded.suggested_filename.removeprefix("cash-receipt-").removesuffix(".pdf")
        api.login(sales, sales_password)
        api.request("/payments/" + receipt_id + "/receipt", expected=403)
        api.request("/products/" + str(product) + "/price-history", expected=403)
        api.bearer = admin
        catalog = api.request("/products/" + str(product))
        api.request("/products/" + str(product), {"sku": catalog["sku"], "name": catalog["name"],
            "unitPrice": 125, "unitCost": 45, "taxRate": 18, "reorderLevel": 1,
            "active": True, "version": catalog["version"], "category": catalog["category"], "brand": catalog["brand"]}, method="PUT")
        last.get_by_role("link", name="Products", exact=True).click()
        last.get_by_label("Search products", exact=True).fill("smoKE-00")
        last.get_by_label("Category filter", exact=True).fill("fixtures")
        last.get_by_label("Brand filter", exact=True).fill("smoke")
        stock_filter = last.get_by_label("Stock status", exact=True)
        stock_filter.select_option("OUT_OF_STOCK")
        apply_catalog = last.get_by_role("button", name="Apply catalog filters", exact=True)
        apply_catalog.click()
        expect(last.get_by_text("No products match these filters.", exact=True)).to_be_visible()
        stock_filter.select_option("LOW_STOCK")
        apply_catalog.click()
        expect(last.get_by_role("cell", name="LOW_STOCK", exact=True)).to_be_visible()
        last.get_by_role("button", name="Price history for Synthetic fixture", exact=True).click()
        history = last.get_by_role("dialog", name="Price history for Synthetic fixture", exact=True)
        expect(history.get_by_role("cell", name="admin", exact=True)).to_be_visible()
        expect(history.get_by_role("cell", name=re.compile("100.00.*125.00"))).to_be_visible()
        last.keyboard.press("Escape")
        expect(history).to_have_count(0)
        last.get_by_role("button", name="Edit", exact=True).click()
        expect(last.get_by_role("button", name="Save & add stock")).to_be_visible()
        last.keyboard.press("Escape")
        last.get_by_role("button", name="Add stock", exact=True).click()
        expect(last.get_by_label("Product ID", exact=True)).to_have_value(str(product))
        last.keyboard.press("Escape")
        last.once("dialog", lambda dialog: dialog.accept())
        last.get_by_role("button", name="Delete", exact=True).click()
        expect(last.get_by_text("No products match these filters.", exact=True)).to_be_visible()
        stock_filter.select_option("INACTIVE")
        apply_catalog.click()
        last.once("dialog", lambda dialog: dialog.accept())
        last.get_by_role("button", name="Restore", exact=True).click()
        expect(last.get_by_text("No products match these filters.", exact=True)).to_be_visible()
        last.get_by_role("link", name="Reports", exact=True).click()
        last.get_by_role("combobox", name="Report type", exact=True).select_option("cash-receipts")
        cash_to = datetime.now(timezone(timedelta(hours=5, minutes=30))).date().isoformat()
        last.get_by_label("From (IST)", exact=True).fill(cash_from)
        last.get_by_label("Through (IST)", exact=True).fill(cash_to)
        last.get_by_role("button", name="Run report", exact=True).click()
        summary = last.get_by_role("group", name="Totals for the selected period", exact=True)
        expect(summary).to_contain_text("Cash received:")
        expect(summary).to_contain_text("118.00")
        expect(summary).to_contain_text("Receipts: 2")

        last.get_by_role("link", name="Notifications", exact=True).click()
        expect(last.get_by_role("heading", name="Built-in workflow rules", exact=True)).to_be_visible()
        rule = last.get_by_role("form", name="Task reminders", exact=True)
        rule.get_by_label("Days early", exact=True).fill("3")
        rule.get_by_role("button", name="Save Task reminders", exact=True).click()
        expect(last.get_by_text("Task reminders updated.", exact=True)).to_be_visible()
        last.get_by_role("button", name="Reload rules", exact=True).click()
        expect(rule.get_by_label("Days early", exact=True)).to_have_value("3")
        assert api.request("/notifications/rules")[0]["advanceDays"] == 3
        expect(last.get_by_role("heading", name="Workflow builder", exact=True)).to_be_visible()
        last.get_by_role("button", name="Create workflow", exact=True).click()
        editor = last.get_by_role("form", name="New workflow", exact=True)
        editor.get_by_label("Rule name", exact=True).fill("Smoke rating workflow")
        editor.locator('select[name="trigger"]').select_option("NEW_CUSTOMER")
        editor.locator('select[name="condition"]').select_option("MIN_RATING")
        editor.locator('select[name="conditionValue"]').select_option("4")
        editor.locator('select[name="action"]').select_option("FLAG")
        editor.get_by_label("Enable this rule", exact=True).check()
        editor.get_by_role("button", name="Save workflow", exact=True).click()
        history = last.get_by_role("button", name="Run history for Smoke rating workflow", exact=True)
        expect(history).to_be_visible()
        history.click()
        expect(last.get_by_role("heading", name="Run history · Smoke rating workflow", exact=True)).to_be_visible()
        configured = api.request("/notifications/rules/custom")
        assert len(configured) == 1 and configured[0]["enabled"] and configured[0]["conditionValue"] == "4"

        last.get_by_role("link", name="Administration", exact=True).click()
        expect(last.get_by_role("heading", name="Custom roles", exact=True)).to_be_visible()
        last.get_by_role("button", name="New custom role", exact=True).click()
        role_form = last.get_by_role("form", name="Custom role permissions", exact=True)
        role_form.get_by_label("Role name", exact=True).fill("Browser lead observer")
        role_form.get_by_role("combobox", name="Built-in template", exact=True).select_option("SALES_EXECUTIVE")
        role_form.get_by_role("combobox", name="Leads", exact=True).select_option("READ")
        role_form.get_by_role("button", name="Create custom role", exact=True).click()
        expect(last.get_by_role("button", name="Edit role Browser lead observer", exact=True)).to_be_visible()
        custom_role = api.request("/admin/custom-roles")[0]
        observer, observer_password = "ci.observer." + nonce, secrets.token_urlsafe(24)
        api.request("/admin/accounts", {"username": observer, "password": observer_password, "role": "SALES_EXECUTIVE",
                                        "customRoleId": custom_role["id"]}, expected=201)
        restricted = open_page(1280, 900)
        sign_in(restricted, origin, observer, observer_password)
        restricted.get_by_role("link", name="Leads", exact=True).click()
        expect(restricted.get_by_role("heading", name="Leads", exact=True)).to_be_visible()
        expect(restricted.get_by_role("link", name="Customers", exact=True)).to_have_count(0)
        expect(restricted.get_by_role("link", name="Administration", exact=True)).to_have_count(0)
        expect(restricted.get_by_role("button", name=re.compile("Add lead", re.IGNORECASE))).to_have_count(0)

        first.get_by_role("button", name="Close", exact=True).click()
        first.get_by_role("link", name="Account security", exact=True).click()
        first.get_by_label("Current password", exact=True).fill(manager_password)
        first.get_by_role("button", name="Get setup key", exact=True).click()
        key = first.get_by_label("Authenticator setup key").inner_text().strip()
        first.get_by_label("Current password", exact=True).fill(manager_password)
        first.get_by_label("Authenticator code", exact=True).fill(factor(key, int(time.time()) // 30 - 1))
        first.get_by_role("button", name="Enable authenticator", exact=True).click()
        expect(first.get_by_role("heading", name="Welcome back", exact=True)).to_be_visible()
        sign_in(first, origin, manager, manager_password, factor(key, int(time.time()) // 30))
        first.get_by_role("link", name="Account security", exact=True).click()
        expect(first.get_by_text("Authenticator is enabled.", exact=True)).to_be_visible()
        first.get_by_role("button", name="Switch to dark mode", exact=True).click()
        expect(first.locator(".shell")).to_have_class(re.compile(r"\bdark\b"))
        first.reload()
        expect(first.get_by_role("heading", name="Account security", exact=True)).to_be_visible()
        expect(first.get_by_text("Authenticator is enabled.", exact=True)).to_be_visible()
        expect(first.locator(".shell")).to_have_class(re.compile(r"\bdark\b"))

        if os.environ.get("CRM_SMOKE_INTEGRATION_SANDBOX") == "1":
            assert api.request("/admin/notification-sandbox")["enabled"]
            assert api.request("/admin/payment-sandbox")["enabled"]
            last.get_by_role("link", name="Administration", exact=True).click()
            delivery = last.get_by_role("article", name="Email and SMS sandbox")
            delivery.get_by_role("button", name="Check notification sandbox", exact=True).click()
            delivery.get_by_label("Delivery channel", exact=True).select_option("SMS")
            delivery.get_by_label("Delivery scenario", exact=True).select_option("RETRY_ONCE")
            delivery.get_by_role("button", name="Run synthetic delivery", exact=True).click()
            expect(delivery.get_by_role("cell", name="Retry pending", exact=True)).to_be_visible()
            delivery.get_by_role("button", name="Retry simulated delivery", exact=True).click()
            expect(delivery.get_by_role("cell", name="Simulated delivery complete", exact=True)).to_be_visible()

            payment = last.get_by_role("article", name="Payment reconciliation sandbox")
            payment.get_by_role("button", name="Check payment sandbox", exact=True).click()
            payment.get_by_label("Payment scenario", exact=True).select_option("DUPLICATE_EVENT")
            payment.get_by_role("button", name="Run synthetic payment test", exact=True).click()
            expect(payment.get_by_role("cell", name="Duplicate ignored", exact=True)).to_be_visible()
            assert api.request("/admin/notification-sandbox")["messages"]
            assert api.request("/admin/payment-sandbox")["runs"]
        one = api.request("/products", {"name":"Basket rice","sku":"CART1","unitPrice":20,"unitCost":12,"taxRate":0,"active":True,"reorderLevel":0}, expected=201)["id"]
        api.request("/inventory/movements", {"productId":one,"warehouse":"MAIN","direction":"IN","quantity":6,"reference":"Basket-stock"},expected=201)
        last.get_by_role("link", name="Sales", exact=True).click()
        last.get_by_role("button", name="Post sale", exact=True).click()
        modal=last.get_by_role("dialog", name="Record transaction")
        modal.get_by_label("Customer name", exact=True).fill("Basket buyer")
        modal.get_by_role("button", name="Add customer", exact=True).click()
        chooser=modal.locator('select[name="productId"]')
        for qty in (1,2):
            expect(chooser.locator("option").filter(has_text="CART1")).to_have_count(1)
            chooser.select_option(value=chooser.locator("option").filter(has_text="CART1").get_attribute("value"))
            modal.get_by_label("Quantity",exact=True).fill(str(qty))
            modal.get_by_role("button",name="Add to list").click()
        modal.get_by_role("button",name="Confirm transaction").click()
        expect(modal).to_have_count(0)
        expect(last.get_by_role("cell",name="Basket rice",exact=True)).to_have_count(2)
        expect(last.get_by_role("cell",name="Basket buyer",exact=True)).to_have_count(2)
        with last.expect_popup() as receipt_tab:
            last.get_by_role("button", name="Print customer receipt").click()
        receipt=receipt_tab.value
        expect(receipt.locator("tbody tr")).to_have_count(2)
        expect(receipt.locator("body")).to_contain_text("Customer: Basket buyer")
        expect(receipt.locator("h2")).to_have_text("Total ₹60.00")
        expect(receipt.locator("tbody tr td:nth-child(2)")).to_have_text(["1","2"])
        assert receipt.pdf(format="A4").startswith(b"%PDF")
        receipt.close()
        last.get_by_role("link",name="Administration",exact=True).click()
        last.locator('input[name="accountUsername"]').fill("shop.staff")
        pw=last.locator('input[name="initialPassword"]')
        pw.fill("short")
        create_btn=last.get_by_role("button",name="Create account",exact=True)
        create_btn.click()
        expect(last.get_by_text("Initial password must contain at least 12 characters.",exact=True)).to_be_visible()
        pw.fill(secrets.token_hex(15))
        create_btn.click()
        expect(last.get_by_text("Created shop.staff.",exact=True)).to_be_visible()
        assert not errors, errors
        browser.close()
    print("Synthetic browser smoke passed: mobile permissions, keyboard navigation, quotation reviews, analytics,"
          " cash billing, multilingual invoice download, workflow builder, MFA and workspace reload.")


if __name__ == "__main__":
    main()
