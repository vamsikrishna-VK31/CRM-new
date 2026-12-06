package com.crmnew.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
class AccountProtectionService {
    record ResetIssue(@NotNull @PositiveOrZero Long version) {}
    record ResetCode(String code,Instant expiresAt) {}
    record ResetRequest(@NotBlank @Size(max=80) String username,
        @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{43}") String code,
        @NotBlank @Size(min=12,max=72) String password) {}
    record Password(@NotBlank @Size(max=72) String password) {}
    record Confirmation(@NotBlank @Size(max=72) String password, @NotBlank @Pattern(regexp="[0-9]{6}") String code) {}
    record FactorStatus(boolean available,boolean enrolled) {}
    record Enrollment(String key,Instant expiresAt) {}
    private final AccountRepository accounts;
    private final AccountProtections protections;
    private final AccountService accountService;
    private final org.springframework.security.crypto.password.PasswordEncoder passwords;
    private final AuthenticatorCodes codes;

    AccountProtectionService(AccountRepository accounts, AccountProtections protections, AccountService accountService,
          org.springframework.security.crypto.password.PasswordEncoder passwords,AuthenticatorCodes codes){
        this.accounts=accounts;this.protections=protections;this.accountService=accountService;
        this.passwords=passwords;this.codes=codes;
    }

    @Transactional
    ResetCode issue(long id,ResetIssue request,String actor){
        var account=accounts.lockById(id).orElseThrow(()->error(NOT_FOUND,"Account not found."));
        if(!account.enabled || account.username.equals(actor))
            throw error(CONFLICT,"Only another enabled workspace account can receive a recovery code.");
        if(!Objects.equals(request.version(),account.version))throw error(CONFLICT,"Reload the account before issuing a code.");
        String raw=Base64.getUrlEncoder().withoutPadding().encodeToString(codes.random(32));
        var state=state(account.id);
        state.resetHash=AuthenticatorCodes.hash(raw);state.resetExpires=Instant.now().plusSeconds(900);state.resetVersion=account.version;
        protections.save(state);
        accountService.audit(actor,account,"PASSWORD_RECOVERY_ISSUED");
        return new ResetCode(raw,state.resetExpires);
    }

    @Transactional
    void reset(ResetRequest input){
        String username=AccountService.canonical(input.username());
        var account=accounts.lockByUsername(username).orElse(null);
        var state=account==null?null:protections.findById(account.id).orElse(null);
        var hash=AuthenticatorCodes.hash(input.code());
        if(account==null||!account.enabled||state==null||state.resetHash==null
                ||!AuthenticatorCodes.equal(state.resetHash,hash)||!state.resetExpires.isAfter(Instant.now())
                ||!Objects.equals(state.resetVersion,account.version))throw error(BAD_REQUEST,"Recovery code is invalid or expired.");
        try{account.passwordHash=passwords.encode(AccountService.requirePassword(input.password()));}
        catch(IllegalArgumentException e){throw error(BAD_REQUEST,e.getMessage());}
        state.clearReset();state.clearPending();
        // An existing authenticator remains mandatory after password recovery.
        accountService.audit(username,account,"PASSWORD_RECOVERY_USED");
    }

    @Transactional(readOnly=true)
    FactorStatus status(String actor){
        if("admin".equals(actor))return new FactorStatus(false,false);
        var row=accounts.findByUsername(actor).flatMap(a->protections.findById(a.id)).orElse(null);
        return new FactorStatus(codes.available(),row!=null&&row.authenticatorSecret!=null);
    }

    @Transactional
    Enrollment begin(String actor,Password password){
        requireKey();
        var account=locked(actor,password.password());
        var state=state(account.id);
        if(state.authenticatorSecret!=null)throw error(CONFLICT,"An authenticator already protects this account.");
        byte[] secret=codes.random(20);
        state.pendingSecret=codes.encrypt(account.id,secret);state.pendingExpires=Instant.now().plusSeconds(600);
        state.pendingVersion=account.version;
        protections.save(state);
        return new Enrollment(codes.secretForDisplay(secret),state.pendingExpires);
    }

    @Transactional
    void confirm(String actor,Confirmation input){
        requireKey();
        var account=locked(actor,input.password());
        var state=state(account.id);
        if(state.authenticatorSecret!=null||state.pendingSecret==null||!state.pendingExpires.isAfter(Instant.now())
                ||!Objects.equals(state.pendingVersion,account.version))
            throw error(CONFLICT,"Start a new authenticator setup before confirming.");
        long step=verify(account.id,state.pendingSecret,-1,input.code());
        state.authenticatorSecret=state.pendingSecret;state.lastStep=step;
        state.clearPending();state.clearReset();
        account.securityRevision++;
        accountService.audit(actor,account,"AUTHENTICATOR_ENABLED");
    }

    @Transactional
    void disable(String actor,Confirmation input){
        requireKey();
        var account=locked(actor,input.password());
        var state=state(account.id);
        if(state.authenticatorSecret==null)throw error(CONFLICT,"No authenticator is enrolled.");
        verify(account.id,state.authenticatorSecret,state.lastStep,input.code());
        state.authenticatorSecret=null;state.lastStep=null;state.clearPending();state.clearReset();
        account.securityRevision++;
        accountService.audit(actor,account,"AUTHENTICATOR_DISABLED");
    }

    @Transactional
    void verifyLogin(AccountService.Credentials user,String code){
        if("admin".equals(user.username()))return; // deployment-managed emergency account
        var account=accounts.lockByUsername(user.username()).orElseThrow(AccountProtectionService::invalid);
        if(!account.enabled || account.version!=user.version())throw invalid();
        var state=protections.findById(account.id).orElse(null);
        if(state==null||state.authenticatorSecret==null)return;
        // A missing encryption key cannot weaken an enrolled account.
        requireKey();
        state.lastStep=verify(account.id,state.authenticatorSecret,state.lastStep,code);
    }

    private long verify(long id,String encrypted,long last,String provided){
        if(provided==null||!provided.matches("[0-9]{6}"))throw invalid();
        byte[] bytes=codes.decrypt(id,encrypted);
        long step=Math.floorDiv(Instant.now().getEpochSecond(),30);
        for(long candidate=step;candidate>=step-1;candidate--)
            if(candidate>last&&AuthenticatorCodes.equal(provided,AuthenticatorCodes.code(bytes,candidate)))return candidate;
        throw invalid();
    }
    private AccountProtection state(long id){
        return protections.findById(id).orElseGet(()->{var row=new AccountProtection();row.accountId=id;return row;});
    }
    private CrmAccount locked(String actor,String password){
        var account=accounts.lockByUsername(actor).orElseThrow(AccountProtectionService::invalid);
        if(!account.enabled||password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72
                ||password.indexOf(0)>=0||!passwords.matches(password,account.passwordHash))throw invalid();
        return account;
    }
    private void requireKey(){ if(!codes.available())throw error(SERVICE_UNAVAILABLE,"Authenticator setup or sign-in is unavailable."); }
    private static ResponseStatusException invalid(){return new ResponseStatusException(UNAUTHORIZED,"Check your password and authenticator code.");}
    private static ResponseStatusException error(org.springframework.http.HttpStatus code,String message){return new ResponseStatusException(code,message);}
}
