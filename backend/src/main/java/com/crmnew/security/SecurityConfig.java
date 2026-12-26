package com.crmnew.security;

import static com.crmnew.security.RoleWritePolicy.Capability.*;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {
    static final String ISSUER = "urn:crm-new:identity", AUDIENCE = "crm-new-api";
    private static final String ADMIN = "SCOPE_super_admin", OWNER = "SCOPE_business_owner",
            MANAGER = "SCOPE_manager", SALES = "SCOPE_sales_executive",
            INVENTORY = "SCOPE_inventory_manager", ACCOUNTANT = "SCOPE_accountant";

    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }

    @Bean SecretKeySpec key(@Value("${crm.jwt-secret}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32 || secret.isBlank()) throw new IllegalArgumentException("JWT secret must have at least 32 bytes");
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean JwtEncoder encoder(SecretKeySpec key) { return new NimbusJwtEncoder(new ImmutableSecret<>(key)); }

    @Bean JwtDecoder decoder(SecretKeySpec key, AccountService accounts, SessionService sessions) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        var issuerAndTime = JwtValidators.createDefaultWithIssuer(ISSUER);
        decoder.setJwtValidator(jwt -> {
            var standard = issuerAndTime.validate(jwt);
            if (standard.hasErrors()) return standard;
            Object version = jwt.getClaims().get("account_version");
            if (jwt.getSubject() != null && jwt.getAudience() != null && jwt.getAudience().contains(AUDIENCE)
                    && jwt.getExpiresAt() != null && version instanceof Number number
                    && accounts.lookup(jwt.getSubject()).filter(account -> account.enabled()
                        && account.version() == number.longValue()
                        && account.role().scope().equals(jwt.getClaims().get("scope"))
                        && customRoleMatches(account.customRoleId(), jwt.getClaims().get(CustomRoleFilter.CUSTOM_ROLE_ID))).isPresent()
                    && sessions.valid(jwt.getClaimAsString("sid"), jwt.getSubject(), number.longValue())) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Invalid account access", null));
        });
        return decoder;
    }

    private static boolean customRoleMatches(Long actual, Object claim) {
        return actual == null ? claim == null : claim instanceof Number number && actual == number.longValue();
    }

    @Bean SecurityFilterChain filter(HttpSecurity http,RoleWritePolicy policy,CustomRoleService roles) throws Exception {
        // Business API writes require a bearer header. The two cookie endpoints enforce SameSite Strict
        // and a non-simple browser header; no cross-origin CORS configuration exposes either endpoint.
        return http.csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new CustomRoleFilter(roles), org.springframework.security.web.access.intercept.AuthorizationFilter.class)
                .authorizeHttpRequests(a -> a
                    .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/shop/items").permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/shop/orders").permitAll()
                    .requestMatchers("/api/admin/shop/**").hasAuthority(ADMIN)
                    .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/refresh", "/api/auth/logout", "/api/auth/password-recovery",
                        "/api/auth/sso-sandbox/challenge", "/api/auth/sso-sandbox/exchange").permitAll()
                    .requestMatchers("/api/auth/authenticator/**", "/api/auth/write-restrictions").authenticated()
                    .requestMatchers(HttpMethod.GET, "/actuator/health/liveness", "/actuator/health/readiness").permitAll()
                    .requestMatchers("/api/admin/**", "/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").hasAuthority(ADMIN)
                    .requestMatchers("/api/reports/employees", "/api/reports/employees/export").hasAnyAuthority(ADMIN, OWNER, MANAGER)
                    .requestMatchers(HttpMethod.POST, "/api/sales-returns").hasAnyAuthority(ADMIN, OWNER, ACCOUNTANT)
                    .requestMatchers(HttpMethod.GET, "/api/sales-returns/**").hasAnyAuthority(ADMIN, OWNER, MANAGER, ACCOUNTANT)
                    .requestMatchers(HttpMethod.GET, "/api/supplier-settlements/**").hasAnyAuthority(ADMIN, OWNER, MANAGER, ACCOUNTANT)
                    .requestMatchers(HttpMethod.POST, "/api/supplier-settlements/**").access(policy.gate(RECORD_SUPPLIER_SETTLEMENT))
                    .requestMatchers(HttpMethod.POST, "/api/analytics/expense-disbursements", "/api/analytics/inventory-valuations").hasAnyAuthority(ADMIN, OWNER, ACCOUNTANT)
                    .requestMatchers(HttpMethod.POST, "/api/payments/*/refunds").access(policy.gate(RECORD_CUSTOMER_REFUND))
                    .requestMatchers(HttpMethod.PUT, "/api/reconciliation/*/unmatch").hasAnyAuthority(ADMIN, OWNER, ACCOUNTANT)
                    .requestMatchers("/api/collections/**", "/api/analytics/**", "/api/reconciliation/**").hasAnyAuthority(ADMIN, OWNER, MANAGER, ACCOUNTANT)
                    .requestMatchers("/api/dashboard/**", "/api/reports/**").hasAnyAuthority(ADMIN, OWNER, MANAGER, ACCOUNTANT)
                    .requestMatchers("/api/notifications/rules", "/api/notifications/rules/**").hasAnyAuthority(ADMIN, OWNER)
                    .requestMatchers("/api/employees/**", "/api/notifications/**").hasAnyAuthority(ADMIN, OWNER, MANAGER)
                    .requestMatchers(HttpMethod.GET, "/api/search").hasAnyAuthority(ADMIN, OWNER, MANAGER, SALES, INVENTORY, ACCOUNTANT)
                    .requestMatchers("/api/orders/approval-policy").hasAnyAuthority(ADMIN, OWNER)
                    .requestMatchers(HttpMethod.POST, "/api/orders/*/approve").access(policy.gate(APPROVE_QUOTES))
                    .requestMatchers(HttpMethod.POST, "/api/orders/*/close-remainder").access(policy.gate(CLOSE_ORDER_REMAINDER))
                    .requestMatchers(HttpMethod.POST, "/api/orders/*/shipments", "/api/orders/*/deliver").access(policy.gate(POST_DELIVERIES))
                    .requestMatchers("/api/orders/**").hasAnyAuthority(ADMIN, OWNER, MANAGER, SALES)
                    .requestMatchers("/api/leads/**", "/api/customers/**", "/api/tasks/**").hasAnyAuthority(ADMIN, OWNER, MANAGER, SALES)
                    .requestMatchers(HttpMethod.GET, "/api/products/*/price-history").hasAnyAuthority(ADMIN, OWNER, MANAGER, INVENTORY)
                    .requestMatchers(HttpMethod.GET, "/api/products/**").hasAnyAuthority(ADMIN, OWNER, MANAGER, SALES, INVENTORY, ACCOUNTANT)
                    .requestMatchers("/api/products/**", "/api/inventory/**", "/api/warehouses/**", "/api/purchases/**", "/api/vendors/**")
                        .hasAnyAuthority(ADMIN, OWNER, MANAGER, INVENTORY)
                    .requestMatchers(HttpMethod.POST, "/api/sales/*/payments").access(policy.gate(RECORD_CUSTOMER_PAYMENT))
                    .requestMatchers(HttpMethod.POST, "/api/invoices", "/api/invoices/consolidated").access(policy.gate(ISSUE_INVOICE))
                    .requestMatchers("/api/payments/**", "/api/expenses/**", "/api/budgets/**", "/api/invoices/**").hasAnyAuthority(ADMIN, OWNER, MANAGER, ACCOUNTANT)
                    .requestMatchers(HttpMethod.GET, "/api/sales/allocation-options/**").hasAnyAuthority(ADMIN, OWNER, MANAGER, SALES)
                    .requestMatchers(HttpMethod.GET, "/api/sales/**").hasAnyAuthority(ADMIN, OWNER, MANAGER, SALES, ACCOUNTANT)
                    .requestMatchers("/api/sales/**").hasAnyAuthority(ADMIN, OWNER, MANAGER, SALES)
                    .anyRequest().denyAll())
                .oauth2ResourceServer(o -> o.jwt(j -> {})).build();
    }
}
