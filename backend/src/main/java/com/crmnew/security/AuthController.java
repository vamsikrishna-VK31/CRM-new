package com.crmnew.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private static final String COOKIE = "crm_refresh";
    private static final long ACCESS_SECONDS = 1800;
    record Login(@NotBlank @Size(max = 80) String username, @NotBlank @Size(max = 72) String password, @jakarta.validation.constraints.Pattern(regexp="[0-9]{6}") String code) {}
    record AuthResult(String token, String role, String username, long expiresIn) {}
    private final AccountService accounts;
    private final PasswordEncoder passwords;
    private final JwtEncoder encoder;
    private final LoginThrottle throttle;
    private final SessionService sessions;
    private final AccountProtectionService protection;
    private final boolean secureCookie;

    AuthController(AccountService accounts, PasswordEncoder passwords, JwtEncoder encoder, LoginThrottle throttle,
                   SessionService sessions, AccountProtectionService protection, @Value("${crm.session-cookie-secure:false}") boolean secureCookie) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.encoder = encoder;
        this.throttle = throttle;
        this.sessions = sessions;
        this.protection = protection;
        this.secureCookie = secureCookie;
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResult> login(@Valid @RequestBody Login input, HttpServletRequest request,
                                            @CookieValue(name = COOKIE, required = false) String priorCookie) {
        throttle.record(request.getRemoteAddr());
        if (input.password().getBytes(StandardCharsets.UTF_8).length > 72 || input.password().indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        var user = accounts.lookup(AccountService.canonical(input.username())).orElse(null);
        boolean matches = passwords.matches(input.password(), user == null ? accounts.fallbackHash() : user.hash());
        if (user == null || !user.enabled() || !matches) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        protection.verifyLogin(user,input.code());
        return reply(sessions.signIn(user, priorCookie));
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResult> refresh(@RequestHeader(name = "X-CRM-Session-Request", required = false) String marker,
                                               @CookieValue(name = COOKIE, required = false) String cookie) {
        requireBrowserMarker(marker);
        var rotation = sessions.refresh(cookie);
        if (rotation.outcome() == SessionService.Outcome.CONCURRENT) {
            // Avoid clearing a newer cookie when a different tab won the rotation race.
            return ResponseEntity.status(HttpStatus.CONFLICT).cacheControl(CacheControl.noStore()).build();
        }
        if (rotation.outcome() == SessionService.Outcome.INVALID) {
            // Do not write a cookie from a stale response. A later login replaces it.
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore()).build();
        }
        return reply(rotation.pair());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@RequestHeader(name = "X-CRM-Session-Request", required = false) String marker,
                                       @CookieValue(name = COOKIE, required = false) String cookie) {
        requireBrowserMarker(marker);
        sessions.revokeCookie(cookie);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    private static void requireBrowserMarker(String marker) {
        if (!"1".equals(marker)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    private ResponseEntity<AuthResult> reply(SessionService.SessionPair s) {
        var user = s.account();
        Instant now = Instant.now();
        long ttl = Math.max(1, Math.min(ACCESS_SECONDS, Duration.between(now, s.expiresAt()).toSeconds()));
        var claims = JwtClaimsSet.builder().issuer(SecurityConfig.ISSUER).audience(List.of(SecurityConfig.AUDIENCE))
                .subject(user.username()).issuedAt(now).expiresAt(now.plusSeconds(ttl))
                .id(UUID.randomUUID().toString()).claim("scope", user.role().scope())
                .claim("sid", s.sessionId()).claim("account_version", user.version()).build();
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie(s.cookie(), Duration.between(now, s.expiresAt())))
                .body(new AuthResult(token, user.role().name(), user.username(), ttl));
    }

    private String cookie(String value, Duration ttl) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secureCookie)
                .sameSite("Strict").path("/api/auth").maxAge(ttl).build().toString();
    }
}
