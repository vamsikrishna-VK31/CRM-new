package com.crmnew.security;

public enum AccountRole {
    SUPER_ADMIN, BUSINESS_OWNER, MANAGER, SALES_EXECUTIVE, INVENTORY_MANAGER, ACCOUNTANT;

    String scope() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
