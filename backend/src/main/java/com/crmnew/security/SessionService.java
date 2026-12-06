package com.crmnew.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SessionService {
    private static final Duration LIFETIME = Duration.ofDays(7);
    private static final Duration RACE_WINDOW = Duration.ofSeconds(8);
    private static final Pattern COOKIE = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.[a-zA-Z0-9_-]{43}");
    private final SessionRepository sessions;
    private final AccountService accounts;
    private final SsoSandboxSettings sandbox;
    private final SecureRandom random = new SecureRandom();

    enum Outcome { OK, INVALID, CONCURRENT }
    record SessionPair(String sessionId, String cookie, Instant expiresAt, AccountService.Credentials account) {}
    record Rotation(Outcome outcome, SessionPair pair) {}
    record Presented(String id, String hash) {}

    SessionService(SessionRepository sessions, AccountService accounts, SsoSandboxSettings sandbox) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.sandbox = sandbox;
    }

    @Transactional
    SessionPair signIn(AccountService.Credentials account, String priorCookie) {
        return signInSandbox(account, priorCookie, null);
    }

    @Transactional
    SessionPair signInSandbox(AccountService.Credentials account, String priorCookie, String sandboxRevision) {
        revokeCookie(priorCookie);
        Instant now = Instant.now();
        var s = new CrmSession();
        s.id = UUID.randomUUID().toString();
        s.username = account.username();
        s.accountVersion = account.version();
        s.sandboxRevision = sandboxRevision;
        s.expiresAt = now.plus(LIFETIME);
        s.rotatedAt = now;
        return issue(s, account);
    }

    @Transactional
    Rotation refresh(String cookie) {
        Presented presented = parse(cookie);
        if (presented == null) return new Rotation(Outcome.INVALID, null);
        CrmSession s = sessions.lock(presented.id()).orElse(null);
        Instant now = Instant.now();
        if (s == null || s.revokedAt != null || !s.expiresAt.isAfter(now)
                || (s.sandboxRevision != null && !s.sandboxRevision.equals(sandbox.revision))) return new Rotation(Outcome.INVALID, null);
        if (!equals(s.refreshHash, presented.hash())) {
            if (equals(s.previousHash, presented.hash())) {
                if (s.rotatedAt.plus(RACE_WINDOW).isAfter(now)) return new Rotation(Outcome.CONCURRENT, null);
                s.revokedAt = now;
            }
            return new Rotation(Outcome.INVALID, null);
        }
        var user = accounts.lookup(s.username).filter(a -> a.enabled() && a.version() == s.accountVersion).orElse(null);
        if (user == null) {
            s.revokedAt = now;
            return new Rotation(Outcome.INVALID, null);
        }
        s.rotatedAt = now;
        s.previousHash = s.refreshHash;
        return new Rotation(Outcome.OK, issue(s, user));
    }

    @Transactional
    void revokeCookie(String cookie) {
        Presented p = parse(cookie);
        if (p == null) return;
        sessions.lock(p.id()).filter(s -> equals(s.refreshHash, p.hash()) || equals(s.previousHash, p.hash()))
                .filter(s -> s.revokedAt == null).ifPresent(s -> s.revokedAt = Instant.now());
    }

    @Transactional(readOnly = true)
    boolean valid(String id, String username, long version) {
        return id != null && id.length() == 36 &&
            sessions.active(id, username, version, Instant.now(), sandbox.revision == null ? "" : sandbox.revision);
    }

    private SessionPair issue(CrmSession session, AccountService.Credentials account) {
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String cookie = session.id + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        session.refreshHash = hash(cookie);
        sessions.save(session);
        return new SessionPair(session.id, cookie, session.expiresAt, account);
    }
    private static Presented parse(String cookie) {
        return cookie == null || cookie.length() != 80 || !COOKIE.matcher(cookie).matches()
                ? null : new Presented(cookie.substring(0, 36), hash(cookie));
    }
    private static boolean equals(String stored, String input) {
        return stored != null && MessageDigest.isEqual(stored.getBytes(StandardCharsets.US_ASCII),
                input.getBytes(StandardCharsets.US_ASCII));
    }
    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
