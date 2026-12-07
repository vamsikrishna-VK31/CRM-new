package com.crmnew.security;

import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class AccountService {
    record Credentials(String username, String hash, AccountRole role, long version, boolean enabled, Long customRoleId) {}
    record AuditView(Long id, String actor, String subject, String action, String detail, Instant recordedAt) {}
    record View(Long id, long version, String username, AccountRole role, boolean enabled, Long customRoleId) {}
    record Create(@NotBlank @Pattern(regexp = "[A-Za-z0-9_.@-]{3,80}") String username,
                  @NotBlank @Size(min = 12, max = 72) String password, @NotNull AccountRole role, @Positive Long customRoleId) {}
    record Update(@NotNull Long version, @NotNull AccountRole role, boolean enabled, @Positive Long customRoleId, Boolean clearCustomRole) {}

    private final AccountRepository accounts;
    private final PasswordEncoder encoder;
    private final AccessAuditRepository audit;
    private final CustomRoleService customRoles;
    private final String bootstrapHash;
    private final long bootstrapVersion;

    AccountService(AccountRepository accounts, AccessAuditRepository audit, PasswordEncoder encoder, CustomRoleService customRoles, @Value("${crm.admin-password}") String password,
                   @Value("${crm.bootstrap-version:0}") long bootstrapVersion) {
        this.accounts = accounts;
        this.audit = audit;
        this.customRoles = customRoles;
        this.encoder = encoder;
        this.bootstrapHash = encoder.encode(requirePassword(password));
        this.bootstrapVersion = bootstrapVersion;
    }

    static String canonical(String name) { return name.strip().toLowerCase(Locale.ROOT); }

    static String requirePassword(String value) {
        if (value == null || value.isBlank() || value.length() < 12
                || value.getBytes(StandardCharsets.UTF_8).length > 72 || value.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Passwords require at least 12 characters and no more than 72 UTF-8 bytes");
        }
        return value;
    }

    @Transactional(readOnly = true)
    Optional<Credentials> lookup(String username) {
        if ("admin".equals(username)) {
            return Optional.of(new Credentials("admin", bootstrapHash, AccountRole.SUPER_ADMIN, bootstrapVersion, true, null));
        }
        return accounts.findByUsername(username).map(a ->
                new Credentials(a.username, a.passwordHash, a.role, a.version, a.enabled, a.customRoleId));
    }

    String fallbackHash() { return bootstrapHash; }

    @Transactional(readOnly = true)
    org.springframework.data.domain.Page<View> list(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return accounts.findAll(PageRequest.of(page, size, Sort.by("username"))).map(AccountService::view);
    }

    @Transactional
    View create(Create input, String actor) {
        String username = canonical(input.username());
        if ("admin".equals(username) || accounts.findByUsername(username).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
        }
        CrmAccount account = new CrmAccount();
        account.username = username;
        try { account.passwordHash = encoder.encode(requirePassword(input.password())); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage()); }
        account.role = input.role();
        customRoles.checkAssignment(input.customRoleId(), input.role(), true);
        account.customRoleId = input.customRoleId();
        account.enabled = true;
        var saved = accounts.saveAndFlush(account);
        audit(actor, saved, "ACCOUNT_CREATED");
        return view(saved);
    }

    @Transactional
    View update(long id, Update input, String actor) {
        CrmAccount account = accounts.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (account.username.equals(actor)) throw new ResponseStatusException(HttpStatus.CONFLICT, "You cannot change your own access");
        if (input.version() != account.version) throw new ResponseStatusException(HttpStatus.CONFLICT, "Reload this account before editing");
        boolean clear = Boolean.TRUE.equals(input.clearCustomRole());
        if (clear && input.customRoleId() != null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a built-in role or a custom role, not both.");
        // Old clients omit customRoleId. They must not silently promote an assigned user
        // to an unrestricted built-in template while changing their enabled status.
        Long selected = clear ? null : input.customRoleId() == null ? account.customRoleId : input.customRoleId();
        if (account.role == input.role() && account.enabled == input.enabled()
                && java.util.Objects.equals(account.customRoleId, selected)) return view(account);
        customRoles.checkAssignment(selected, input.role(), input.enabled());
        account.customRoleId = selected;
        account.role = input.role();
        account.enabled = input.enabled();
        var saved = accounts.saveAndFlush(account);
        audit(actor, saved, "ACCOUNT_ACCESS_CHANGED");
        return view(saved);
    }

    @Transactional(readOnly = true)
    org.springframework.data.domain.Page<AuditView> auditLog(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return audit.findAll(PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id")))
                .map(x -> new AuditView(x.id, x.actor, x.subject, x.action, x.detail, x.recordedAt));
    }

    void audit(String actor, CrmAccount account, String action) {
        AccessAudit event = new AccessAudit();
        event.actor = actor;
        event.subject = account.username;
        event.action = action;
        event.detail = account.role.name() + (account.customRoleId == null ? "" : ", custom role #" + account.customRoleId)
            + (account.enabled ? ", enabled" : ", disabled");
        event.recordedAt = Instant.now();
        audit.save(event);
    }

    private static View view(CrmAccount a) { return new View(a.id, a.version, a.username, a.role, a.enabled, a.customRoleId); }
}
