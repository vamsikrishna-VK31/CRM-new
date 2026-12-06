package com.crmnew.security;

import jakarta.persistence.*;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.crmnew.security.AccountRole.*;

@Service
class RoleWritePolicy {
    enum Capability {
        APPROVE_QUOTES(BUSINESS_OWNER,MANAGER),
        POST_DELIVERIES(BUSINESS_OWNER,MANAGER,SALES_EXECUTIVE),
        CLOSE_ORDER_REMAINDER(BUSINESS_OWNER,MANAGER),
        RECORD_CUSTOMER_PAYMENT(BUSINESS_OWNER,MANAGER,ACCOUNTANT),
        ISSUE_INVOICE(BUSINESS_OWNER,ACCOUNTANT),
        RECORD_CUSTOMER_REFUND(BUSINESS_OWNER,ACCOUNTANT),
        RECORD_SUPPLIER_SETTLEMENT(BUSINESS_OWNER,ACCOUNTANT);

        final Set<AccountRole> eligible;
        Capability(AccountRole... eligible){this.eligible=Set.of(eligible);}
    }
    record Row(AccountRole role,Capability capability,Long version,boolean restricted) {}
    record Change(@PositiveOrZero Long version,@NotNull Boolean restricted) {}
    private final RoleWriteRestrictions restrictions;
    private final AccessAuditRepository audit;

    RoleWritePolicy(RoleWriteRestrictions restrictions, AccessAuditRepository audit){
        this.restrictions=restrictions;this.audit=audit;
    }
    @Transactional(readOnly=true)
    List<Row> list(){
        var saved=restrictions.findAll();
        return Arrays.stream(Capability.values()).flatMap(c->Arrays.stream(AccountRole.values()).filter(c.eligible::contains)
            .map(r->saved.stream().filter(e->e.role==r&&e.capability==c).findFirst()
                .map(RoleWritePolicy::view).orElseGet(()->new Row(r,c,null,false)))).toList();
    }
    @Transactional(readOnly=true)
    Set<Capability> blocked(String scope){
        return Arrays.stream(AccountRole.values()).filter(r->r.scope().equals(scope)).findFirst()
            .map(r->restrictions.findByRoleAndRestrictedTrue(r).stream().map(x->x.capability)
              .collect(java.util.stream.Collectors.toUnmodifiableSet())).orElse(Set.of());
    }
    @Transactional
    Row change(AccountRole role, Capability capability,Change input,String actor){
        if(!capability.eligible.contains(role))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"The selected role cannot perform this action.");
        var state=restrictions.findByRoleAndCapability(role,capability).orElse(null);
        if(!Objects.equals(input.version(),state==null?null:state.version))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Reload the permission policy before editing.");
        if(state==null && !input.restricted())return new Row(role,capability,null,false);
        if(state!=null && state.restricted==input.restricted())return view(state);
        if(state==null){state=new RoleWriteRestriction();state.role=role;state.capability=capability;}
        state.restricted=input.restricted();
        RoleWriteRestriction saved;
        try{saved=restrictions.saveAndFlush(state);}
        catch(DataIntegrityViolationException | org.springframework.dao.OptimisticLockingFailureException e){
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Reload the permission policy before editing.");
        }
        var entry=new AccessAudit();
        entry.actor=actor;entry.subject=role.name();entry.action="ROLE_PERMISSION_CHANGED";
        entry.detail=capability.name()+(saved.restricted?" restricted":" restored");entry.recordedAt=Instant.now();
        audit.save(entry);
        return view(saved);
    }
    AuthorizationManager<RequestAuthorizationContext> gate(Capability capability){
        return (authentication, context)->{
            var user=authentication.get();
            if(user==null||!user.isAuthenticated())return new AuthorizationDecision(false);
            var scopes=user.getAuthorities().stream().map(a->a.getAuthority()).collect(java.util.stream.Collectors.toSet());
            if(scopes.contains(SUPER_ADMIN.authority()))return new AuthorizationDecision(true);
            boolean allowed=capability.eligible.stream().anyMatch(r->scopes.contains(r.authority())
                 && !restrictions.existsByRoleAndCapabilityAndRestrictedTrue(r,capability));
            return new AuthorizationDecision(allowed);
        };
    }
    private static Row view(RoleWriteRestriction r){return new Row(r.role,r.capability,r.version,r.restricted);}
}

@Entity
@Table(name="crm_role_write_restriction",uniqueConstraints=@UniqueConstraint(columnNames={"role","capability"}))
class RoleWriteRestriction {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @Version Long version;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=32) AccountRole role;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=48) RoleWritePolicy.Capability capability;
    @Column(nullable=false) boolean restricted;
}

interface RoleWriteRestrictions extends JpaRepository<RoleWriteRestriction,Long> {
    Optional<RoleWriteRestriction> findByRoleAndCapability(AccountRole role,RoleWritePolicy.Capability capability);
    boolean existsByRoleAndCapabilityAndRestrictedTrue(AccountRole role,RoleWritePolicy.Capability capability);
    List<RoleWriteRestriction> findByRoleAndRestrictedTrue(AccountRole role);
}
