package com.crmnew.security;

import com.crmnew.security.CustomPermissions.Area;
import com.crmnew.security.CustomPermissions.Level;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CustomRoleService {
    private static final int MAX_ROLES = 100;
    record View(Long id, long version, String name, AccountRole baseRole, boolean enabled, Map<Area, Level> permissions) {}
    record Profile(String name, boolean enabled, Map<Area, Level> permissions) {}
    record Option(Area area, String label, List<AccountRole> readTemplates, List<AccountRole> writeTemplates) {}
    record Create(@NotBlank @Size(max = 64) String name, @NotNull AccountRole baseRole,
                  @NotNull Map<Area, Level> permissions) {}
    record Update(@NotNull @PositiveOrZero Long version, @NotBlank @Size(max = 64) String name,
                  @NotNull Boolean enabled, @NotNull Map<Area, Level> permissions) {}

    private final CustomRoleRepository roles;
    private final AccessAuditRepository audit;

    CustomRoleService(CustomRoleRepository roles, AccessAuditRepository audit) {
        this.roles = roles;
        this.audit = audit;
    }

    List<Option> options() {
        return Arrays.stream(Area.values())
            .map(area -> new Option(area, area.label, area.readers.stream().sorted().toList(), area.writers.stream().sorted().toList()))
            .toList();
    }

    @Transactional(readOnly = true)
    List<View> list() {
        return roles.findAll(Sort.by("nameKey")).stream().map(CustomRoleService::view).toList();
    }

    @Transactional(readOnly = true)
    Profile profile(Long id, AccountRole role) {
        if (id == null) return null;
        return roles.effective(id).filter(r -> r.baseRole == role)
            .map(r -> new Profile(r.name, r.enabled, r.enabled ? Map.copyOf(r.permissions) : Map.of()))
            .orElseGet(() -> new Profile("Unavailable custom role", false, Map.of()));
    }

    // Called within the account write transaction so the custom role cannot be disabled during assignment.
    void checkAssignment(Long id, AccountRole role, boolean enabled) {
        if (id == null) return;
        var custom = roles.lock(id).orElseThrow(() -> invalid("Select an existing custom role."));
        if (custom.baseRole != role || (enabled && !custom.enabled))
            throw invalid("The custom role must be enabled and match the account template.");
    }

    @Transactional
    View create(Create input, String actor) {
        if (roles.count() >= MAX_ROLES) throw new ResponseStatusException(HttpStatus.CONFLICT, "The workspace has reached its custom role limit.");
        var role = new CrmCustomRole();
        role.baseRole = input.baseRole();
        role.enabled = true;
        role.permissions.putAll(validate(role.baseRole, input.permissions()));
        name(role, input.name());
        save(role);
        event(actor, role, "CUSTOM_ROLE_CREATED", role.name + " (" + role.baseRole.name() + ")");
        auditGrants(actor, role, Map.of());
        return view(role);
    }

    @Transactional
    View update(long id, Update input, String actor) {
        var role = roles.lock(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (input.version() != role.version)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Reload the custom role before editing.");
        var next = validate(role.baseRole, input.permissions());
        var previous = new EnumMap<Area, Level>(Area.class);
        previous.putAll(role.permissions);
        String oldName = role.name;
        boolean oldEnabled = role.enabled;
        name(role, input.name());
        role.enabled = input.enabled();
        if (!previous.equals(next)) {
            role.permissions.clear();
            role.permissions.putAll(next);
        }
        save(role);
        if (!oldName.equals(role.name)) event(actor, role, "CUSTOM_ROLE_RENAMED", "Previous name: " + oldName);
        if (oldEnabled != role.enabled) event(actor, role, "CUSTOM_ROLE_STATUS_CHANGED", role.enabled ? "Enabled" : "Disabled");
        auditGrants(actor, role, previous);
        return view(role);
    }

    private void save(CrmCustomRole role) {
        try { roles.saveAndFlush(role); }
        catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A custom role already uses that name.");
        }
    }

    private void auditGrants(String actor, CrmCustomRole role, Map<Area, Level> before) {
        for (Area area : Area.values()) {
            var previous = before.get(area);
            var current = role.permissions.get(area);
            if (previous != current)
                event(actor, role, "CUSTOM_ROLE_PERMISSION_CHANGED",
                    area.name() + ": " + Objects.toString(previous, "NONE") + " → " + Objects.toString(current, "NONE"));
        }
    }

    private void event(String actor, CrmCustomRole role, String action, String detail) {
        var entry = new AccessAudit();
        entry.actor = actor;
        entry.subject = "Role #" + role.id;
        entry.action = action;
        entry.detail = detail;
        entry.recordedAt = Instant.now();
        audit.save(entry);
    }

    private static void name(CrmCustomRole role, String name) {
        role.name = java.text.Normalizer.normalize(name.strip(), java.text.Normalizer.Form.NFC);
        if (!role.name.matches("[\\p{L}\\p{M}\\p{N} ._-]{2,64}"))
            throw invalid("Use 2–64 letters, numbers, spaces, periods, hyphens, or underscores for a role name.");
        var key = role.name.toLowerCase(Locale.ROOT);
        if (key.length() > 64)
            throw invalid("This role name is too long.");
        String reservedName = key.replace(' ', '_').replace('-', '_');
        if (Arrays.stream(AccountRole.values()).anyMatch(r -> r.scope().equals(reservedName)))
            throw invalid("Choose a name different from the built-in roles.");
        role.nameKey = key;
    }

    private static Map<Area, Level> validate(AccountRole base, Map<Area, Level> grants) {
        if (base == AccountRole.SUPER_ADMIN)
            throw invalid("Super Admin cannot be used as a custom role template.");
        grants.forEach((area, level) -> {
            if (area == null || level == null || !area.supports(base, level))
                throw invalid("A selected permission exceeds the template’s access.");
        });
        return grants;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static View view(CrmCustomRole role) {
        return new View(role.id, role.version, role.name, role.baseRole, role.enabled, Map.copyOf(role.permissions));
    }
}
