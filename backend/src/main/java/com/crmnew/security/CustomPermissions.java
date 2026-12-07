package com.crmnew.security;

import static com.crmnew.security.AccountRole.*;
import static com.crmnew.security.CustomPermissions.Area.*;
import static org.springframework.http.HttpMethod.*;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * Explicit endpoint allowlist for custom roles. This is an additional gate, not a replacement
 * for the existing request/service policy. A future endpoint is closed until added here.
 */
final class CustomPermissions {
    enum Level { READ, WRITE }

    private static final class Template {
        private static final Set<AccountRole> CORE = Set.of(BUSINESS_OWNER, MANAGER);
        private static final Set<AccountRole> FINANCE = Set.of(BUSINESS_OWNER, MANAGER, ACCOUNTANT);
        private static final Set<AccountRole> FINANCE_WRITE = Set.of(BUSINESS_OWNER, ACCOUNTANT);
        private static final Set<AccountRole> SALES_TEAM = Set.of(BUSINESS_OWNER, MANAGER, SALES_EXECUTIVE);
        private static final Set<AccountRole> STOCK = Set.of(BUSINESS_OWNER, MANAGER, INVENTORY_MANAGER);
        private static final Set<AccountRole> SALES_READ = Set.of(BUSINESS_OWNER, MANAGER, SALES_EXECUTIVE, ACCOUNTANT);
        private static final Set<AccountRole> PRODUCT_READ = Set.of(BUSINESS_OWNER, MANAGER, SALES_EXECUTIVE, INVENTORY_MANAGER, ACCOUNTANT);

    }

    enum Area {
        LEADS("Leads", Template.SALES_TEAM, Template.SALES_TEAM),
        CUSTOMERS("Customers", Template.SALES_TEAM, Template.SALES_TEAM),
        TASKS("Tasks", Template.SALES_TEAM, Template.SALES_TEAM),
        ORDERS("Order pipeline", Template.SALES_TEAM, Template.SALES_TEAM),
        SALES("Sales", Template.SALES_READ, Template.SALES_TEAM),
        PRODUCTS("Products and prices", Template.PRODUCT_READ, Template.STOCK),
        INVENTORY("Inventory, stock tracking and warehouses", Template.STOCK, Template.STOCK),
        PURCHASES("Purchases and vendors", Template.STOCK, Template.STOCK),
        SUPPLIER_SETTLEMENTS("Supplier settlements", Template.FINANCE, Template.FINANCE_WRITE),
        INVOICES("Invoices and PDFs", Template.FINANCE, Template.FINANCE_WRITE),
        PAYMENTS("Payments, cash receipts and refunds", Template.FINANCE, Template.FINANCE),
        COLLECTIONS("Collections", Template.FINANCE, Template.FINANCE),
        RECONCILIATION("Existing bank reconciliation records", Template.FINANCE, Set.of()),
        SALES_RETURNS("Sales returns", Template.FINANCE, Template.FINANCE_WRITE),
        EXPENSES("Expenses", Template.FINANCE, Template.FINANCE),
        BUDGETS("Budgets", Template.FINANCE, Template.FINANCE),
        EMPLOYEES("Employees and attendance", Template.CORE, Template.CORE),
        DASHBOARD("Dashboard (business-wide summaries)", Template.FINANCE, Set.of()),
        ANALYTICS("Profit and business analytics (business-wide data)", Template.FINANCE, Template.FINANCE_WRITE),
        REPORTS("Reporting and export access", Template.FINANCE, Set.of()),
        NOTIFICATIONS("In-app notifications (cross-workspace alerts)", Template.CORE, Template.CORE);

        final String label;
        final Set<AccountRole> readers;
        final Set<AccountRole> writers;

        Area(String label, Set<AccountRole> readers, Set<AccountRole> writers) {
            this.label = label;
            this.readers = readers;
            this.writers = writers;
        }

        boolean supports(AccountRole role, Level level) {
            return level == Level.WRITE ? writers.contains(role) : readers.contains(role);
        }
    }

    private record Rule(PathPatternRequestMatcher matcher, Level level, Set<Area> areas) {
        boolean permits(Map<Area, Level> grants) {
            return areas.stream().allMatch(area -> level == Level.READ ? grants.containsKey(area) : grants.get(area) == Level.WRITE);
        }
    }

    private static final List<Rule> RULES = createRules();

    private CustomPermissions() {}

    static boolean permits(HttpServletRequest request, Map<Area, Level> grants) {
        return RULES.stream().filter(rule -> rule.matcher.matches(request)).findFirst()
                .map(rule -> rule.permits(grants)).orElse(false);
    }

    private static List<Rule> createRules() {
        List<Rule> rules = new ArrayList<>();
        var b = new Builder(rules);
        b.read(LEADS, "/leads", "/leads/{id:[0-9]+}", "/leads/board");
        b.read(CUSTOMERS, "/customers", "/customers/{id:[0-9]+}");
        b.read(Set.of(CUSTOMERS, SALES, PAYMENTS), "/customers/{id:[0-9]+}/timeline");
        for (Area contacts : List.of(LEADS, CUSTOMERS)) {
            String root = "/" + contacts.name().toLowerCase(java.util.Locale.ROOT);
            b.read(contacts, root+"/filtered", root+"/views", root+"/{id:[0-9]+}/communications", root+"/{id:[0-9]+}/tags");
            b.write(POST, contacts, root, root+"/views", root+"/{id:[0-9]+}/communications", root+"/{id:[0-9]+}/tags");
            b.write(PUT, contacts, root+"/{id:[0-9]+}");
            b.write(DELETE, contacts, root+"/{id:[0-9]+}", root+"/views/{id:[0-9]+}", root+"/{id:[0-9]+}/tags/{tag}");
        }
        b.write(PATCH, LEADS, "/leads/{id:[0-9]+}/stage");
        b.add(POST, Level.WRITE, Set.of(LEADS, CUSTOMERS), "/leads/{id:[0-9]+}/convert");
        b.read(TASKS, "/tasks");
        b.write(POST, TASKS, "/tasks");
        b.write(PATCH, TASKS, "/tasks/{id:[0-9]+}/status");
        b.read(ORDERS, "/orders", "/orders/{id:[0-9]+}", "/orders/{id:[0-9]+}/revisions", "/orders/{id:[0-9]+}/approval-review",
            "/orders/{id:[0-9]+}/allocation-options/{line:[0-9]+}", "/orders/{id:[0-9]+}/shipments");
        b.write(POST, ORDERS, "/orders", "/orders/{id:[0-9]+}/approve", "/orders/{id:[0-9]+}/shipments", "/orders/{id:[0-9]+}/deliver",
            "/orders/{id:[0-9]+}/close-remainder", "/orders/{id:[0-9]+}/order", "/orders/{id:[0-9]+}/cancel");
        b.write(PUT, ORDERS, "/orders/{id:[0-9]+}/quotation");
        b.read(SALES, "/sales", "/sales/allocation-options/{id:[0-9]+}");
        b.write(POST, SALES, "/sales");
        b.write(POST, PAYMENTS, "/sales/{id:[0-9]+}/payments");
        b.read(PRODUCTS, "/products", "/products/{id:[0-9]+}", "/products/lookup", "/products/{id:[0-9]+}/price-history");
        b.write(POST, PRODUCTS, "/products");
        b.write(PUT, PRODUCTS, "/products/{id:[0-9]+}");
        b.read(INVENTORY, "/inventory", "/warehouses", "/warehouses/unregistered", "/warehouses/balances");
        b.write(POST, INVENTORY, "/inventory/movements", "/inventory/transfers", "/warehouses");
        b.write(PUT, INVENTORY, "/warehouses");
        String tracking = "/inventory/tracking";
        String product = tracking+"/products/{id:[0-9]+}";
        String identity = tracking+"/identities/{id:[0-9]+}";
        b.read(INVENTORY, product+"/identities", product+"/quarantine", product+"/quarantine/disposals", product+"/balance",
            product+"/counts", identity+"/movements", identity+"/balance", identity+"/counts");
        b.write(POST, INVENTORY, product+"/identities", product+"/counts", identity+"/movements",
            identity+"/counts", tracking+"/quarantine/{id:[0-9]+}/disposal");
        b.write(PUT, INVENTORY, product+"/mode");
        b.read(PURCHASES, "/vendors", "/purchases", "/purchases/{id:[0-9]+}", "/purchases/{id:[0-9]+}/return-options/{product:[0-9]+}",
            "/purchases/{id:[0-9]+}/returns", "/purchases/{id:[0-9]+}/receipts");
        b.write(POST, PURCHASES, "/vendors", "/purchases", "/purchases/{id:[0-9]+}/order", "/purchases/{id:[0-9]+}/returns",
            "/purchases/{id:[0-9]+}/receipts", "/purchases/{id:[0-9]+}/receive");
        b.read(SUPPLIER_SETTLEMENTS, "/supplier-settlements", "/supplier-settlements/{id:[0-9]+}",
            "/supplier-settlements/batches", "/supplier-settlements/{id:[0-9]+}/supplier-invoices");
        b.read(Set.of(SUPPLIER_SETTLEMENTS, RECONCILIATION), "/supplier-settlements/debit-matches");
        b.write(POST, SUPPLIER_SETTLEMENTS, "/supplier-settlements/{id:[0-9]+}", "/supplier-settlements/batches",
            "/supplier-settlements/{id:[0-9]+}/supplier-invoices");
        b.read(INVOICES, "/invoices", "/invoices/{id:[0-9]+}", "/invoices/{id:[0-9]+}/pdf");
        b.write(POST, INVOICES, "/invoices", "/invoices/consolidated");
        b.read(PAYMENTS, "/payments", "/payments/{id:[0-9]+}/receipt", "/payments/{id:[0-9]+}/refunds");
        b.write(POST, PAYMENTS, "/payments/{id:[0-9]+}/refunds");
        b.read(COLLECTIONS, "/collections");
        b.write(PUT, COLLECTIONS, "/collections/{id:[0-9]+}/follow-up");
        b.read(RECONCILIATION, "/reconciliation", "/reconciliation/{id:[0-9]+}/history");
        b.read(SALES_RETURNS, "/sales-returns", "/sales-returns/{id:[0-9]+}", "/sales-returns/options/{id:[0-9]+}");
        b.write(POST, SALES_RETURNS, "/sales-returns");
        b.read(EXPENSES, "/expenses", "/expenses/summary");
        b.write(POST, EXPENSES, "/expenses");
        b.read(BUDGETS, "/budgets");
        b.write(POST, BUDGETS, "/budgets");
        b.write(PUT, BUDGETS, "/budgets/{id:[0-9]+}");
        b.read(EMPLOYEES, "/employees", "/employees/attendance", "/employees/{id:[0-9]+}/assignments",
            "/employees/{id:[0-9]+}/assignments/history", "/employees/{id:[0-9]+}/performance");
        b.write(POST, EMPLOYEES, "/employees", "/employees/{id:[0-9]+}/assignments", "/employees/{id:[0-9]+}/assignments/{assignment:[0-9]+}/release");
        b.write(PUT, EMPLOYEES, "/employees/{id:[0-9]+}", "/employees/{id:[0-9]+}/attendance/{date}");
        b.read(DASHBOARD, "/dashboard", "/dashboard/overview");
        b.read(ANALYTICS, "/analytics");
        b.write(POST, ANALYTICS, "/analytics/expense-disbursements", "/analytics/inventory-valuations");
        var reports = Map.of("sales", SALES, "customers", CUSTOMERS, "payments", PAYMENTS, "invoices", INVOICES,
            "inventory", INVENTORY, "expenses", EXPENSES, "profit", ANALYTICS, "employees", EMPLOYEES);
        reports.forEach((kind, area) -> b.read(Set.of(REPORTS, area), "/reports/"+kind, "/reports/"+kind+"/export"));
        // The cash summary belongs to Payments; it deliberately does not include bank or online entries.
        b.read(Set.of(REPORTS, PAYMENTS), "/reports/cash-receipts", "/reports/cash-receipts/export");
        b.read(NOTIFICATIONS, "/notifications");
        b.write(PUT, NOTIFICATIONS, "/notifications/{key}/read");
        b.read(Set.of(), "/auth/authenticator", "/auth/write-restrictions");
        b.add(POST, Level.WRITE, Set.of(), "/auth/authenticator/setup", "/auth/authenticator/confirm", "/auth/authenticator/disable");
        return List.copyOf(rules);
    }

    private record Builder(List<Rule> rules) {
        void read(Area area, String... paths) { read(Set.of(area), paths); }
        void read(Set<Area> areas, String... paths) {
            add(GET, Level.READ, areas, paths);
            add(HEAD, Level.READ, areas, paths);
        }
        void write(HttpMethod method, Area area, String... paths) { add(method, Level.WRITE, Set.of(area), paths); }
        void add(HttpMethod method, Level level, Set<Area> areas, String... paths) {
            for (String path : paths) rules.add(new Rule(PathPatternRequestMatcher.withDefaults().matcher(method, "/api"+path), level, areas));
        }
    }
}
