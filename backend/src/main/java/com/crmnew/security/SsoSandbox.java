package com.crmnew.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class SsoSandbox {
    private static final long TTL = 120;
    private static final int CAP = 500;
    private static final Pattern SECRET = Pattern.compile("[A-Za-z0-9_-]{43}");
    static final String SUBJECT = "[!-~]{1,255}";

    record Challenge(String nonce, String browserSecret, String issuer, String clientId) {}
    private record Pending(String browserHash, Instant expiresAt) {}
    private final SsoSandboxSettings settings;
    private final AccountRepository accounts;
    private final AccountService accountService;
    private final SsoSandboxIdentities identities;
    private final AccountProtectionService protection;
    private final SessionService sessions;
    private final SecureRandom random = new SecureRandom();
    // Process-local: sandbox is intentionally single-instance. Restart invalidates all pending challenges.
    private final Map<String,Pending> pending = new HashMap<>();

    SsoSandbox(SsoSandboxSettings settings, AccountRepository accounts, AccountService accountService,
               SsoSandboxIdentities identities, AccountProtectionService protection, SessionService sessions) {
        this.settings = settings; this.accounts = accounts; this.accountService = accountService;
        this.identities = identities; this.protection = protection; this.sessions = sessions;
    }

    void requireEnabled() {
        if (settings.decoder == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    synchronized Challenge start() {
        requireEnabled();
        Instant now = Instant.now();
        pending.values().removeIf(value -> !value.expiresAt.isAfter(now));
        if (pending.size() >= CAP) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        String nonce = randomToken(), state = randomToken();
        pending.put(nonce, new Pending(SsoSandboxSettings.sha256(state), now.plusSeconds(TTL)));
        return new Challenge(nonce, state, settings.issuer, settings.client);
    }

    @Transactional
    SessionService.SessionPair exchange(String assertion, String state, String code, String priorCookie) {
        requireEnabled();
        if (state == null || !SECRET.matcher(state).matches()) throw denied();
        Jwt jwt;
        try { jwt = settings.decoder.decode(assertion); }
        catch (JwtException | IllegalArgumentException invalid) { throw denied(); }
        var claims = jwt.getClaims();
        var audience = jwt.getAudience();
        Object authorizedParty = claims.get("azp"), nonce = claims.get("nonce");
        String subject = jwt.getSubject();
        Instant now = Instant.now(), issued = jwt.getIssuedAt(), expires = jwt.getExpiresAt();
        if (audience == null || audience.isEmpty() || !audience.contains(settings.client)
                || ((audience.size() > 1 || authorizedParty != null) && !settings.client.equals(authorizedParty))
                || issued == null || issued.isBefore(now.minusSeconds(TTL)) || issued.isAfter(now.plusSeconds(5))
                || expires == null || !expires.isAfter(now) || !expires.isAfter(issued)
                || expires.isAfter(issued.plusSeconds(TTL)) || subject == null || !subject.matches(SUBJECT)
                || !(nonce instanceof String value) || !consume(value,state,now)) throw denied();
        String subjectHash = SsoSandboxSettings.sha256(subject);
        long id = identities.linkedAccount(settings.issuer, subjectHash).orElseThrow(SsoSandbox::denied);
        var account = accounts.lockById(id).orElseThrow(SsoSandbox::denied);
        // Recheck after taking the same account lock that manual unlink uses.
        if (!eligible(account) || identities.linkedAccount(settings.issuer,subjectHash).filter(x -> x == id).isEmpty()) throw denied();
        var local = new AccountService.Credentials(account.username,account.passwordHash,account.role,account.version,account.enabled,account.customRoleId);
        protection.verifyLogin(local, code);
        var pair = sessions.signInSandbox(local, priorCookie, settings.revision);
        accountService.audit(local.username(), account, "SANDBOX_SSO_SIGNED_IN");
        return pair;
    }

    @Transactional
    void link(long accountId, String subject, String actor) {
        requireEnabled();
        var account = accounts.lockById(accountId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!eligible(account)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Link an active non-privileged sandbox account");
        String hash = SsoSandboxSettings.sha256(subject);
        var existing = identities.linkForAccount(settings.issuer, account.id).orElse(null);
        if (existing != null && existing.subjectHash.equals(hash)) return;
        if (existing != null || identities.linkedAccount(settings.issuer, hash).isPresent())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Identity already linked");
        var link = new SsoSandboxIdentity();
        link.account = account; link.issuer = settings.issuer; link.subjectHash = hash;
        identities.saveAndFlush(link);
        accountService.audit(actor, account, "SANDBOX_SSO_LINKED");
    }

    @Transactional
    void unlink(long accountId, String actor) {
        requireEnabled();
        var account = accounts.lockById(accountId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var link = identities.linkForAccount(settings.issuer, account.id).orElse(null);
        if (link == null) return;
        identities.delete(link);
        account.securityRevision++; // Forces account-version change and immediate revocation of old access and refresh.
        accounts.flush();
        accountService.audit(actor, account, "SANDBOX_SSO_UNLINKED");
    }

    private static boolean eligible(CrmAccount account) {
        return account.enabled && account.username.startsWith("sandbox.") && account.role != AccountRole.SUPER_ADMIN && account.role != AccountRole.BUSINESS_OWNER;
    }

    private String randomToken() {
        byte[] bytes = new byte[32]; random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private synchronized boolean consume(String nonce, String state, Instant now) {
        var saved = pending.get(nonce);
        if (saved == null || !saved.expiresAt.isAfter(now)) return false;
        if (!MessageDigest.isEqual(saved.browserHash.getBytes(StandardCharsets.US_ASCII),
                SsoSandboxSettings.sha256(state).getBytes(StandardCharsets.US_ASCII))) return false;
        pending.remove(nonce);
        return true;
    }

    private static ResponseStatusException denied() { return new ResponseStatusException(HttpStatus.UNAUTHORIZED); }
}
