package com.crmnew.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

final class CustomRoleFilter extends OncePerRequestFilter {
    static final String CUSTOM_ROLE_ID = "custom_role_id";
    private final CustomRoleService roles;

    CustomRoleFilter(CustomRoleService roles) { this.roles = roles; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var user = SecurityContextHolder.getContext().getAuthentication();
        if (user instanceof JwtAuthenticationToken bearer
                && bearer.getToken().getClaims().get(CUSTOM_ROLE_ID) instanceof Number customRole) {
            var profile = roles.profile(customRole.longValue(),
                AccountRole.valueOf(bearer.getToken().getClaimAsString("scope").toUpperCase(java.util.Locale.ROOT)));
            var grants = profile.permissions(); // A disabled or missing role resolves to no grants.
            if (!CustomPermissions.permits(request, grants)) throw new AccessDeniedException("Custom role denies this operation");
        }
        chain.doFilter(request, response);
    }
}
