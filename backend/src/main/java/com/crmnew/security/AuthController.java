package com.crmnew.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    record Login(@NotBlank @Size(max = 80) String username, @NotBlank @Size(max = 72) String password) {}
    private final AccountService accounts;
    private final PasswordEncoder passwords;
    private final JwtEncoder encoder;
    private final LoginThrottle throttle;

    AuthController(AccountService accounts, PasswordEncoder passwords, JwtEncoder encoder, LoginThrottle throttle) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.encoder = encoder;
        this.throttle = throttle;
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, String>> login(@Valid @RequestBody Login input, HttpServletRequest request) {
        throttle.record(request.getRemoteAddr());
        if (input.password().getBytes(StandardCharsets.UTF_8).length > 72 || input.password().indexOf(0) >= 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        AccountService.Credentials user = accounts.lookup(AccountService.canonical(input.username())).orElse(null);
        boolean matches = passwords.matches(input.password(), user == null ? accounts.fallbackHash() : user.hash());
        if (user == null || !user.enabled() || !matches) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(SecurityConfig.ISSUER).audience(List.of(SecurityConfig.AUDIENCE))
                .subject(user.username()).issuedAt(now).expiresAt(now.plusSeconds(1800))
                .id(UUID.randomUUID().toString()).claim("scope", user.role().scope())
                .claim("account_version", user.version()).build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of(
                "token", encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue(),
                "role", user.role().name(), "username", user.username()));
    }
}
