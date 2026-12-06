package com.crmnew.security;

import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import java.util.Set;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

@RestController
class RoleWritePolicyController {
    private final RoleWritePolicy policy;
    RoleWritePolicyController(RoleWritePolicy policy){this.policy=policy;}

    @GetMapping("/api/admin/write-permissions")
    ResponseEntity<List<RoleWritePolicy.Row>> list(){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(policy.list());
    }

    @PutMapping("/api/admin/write-permissions/{role}/{capability}")
    ResponseEntity<RoleWritePolicy.Row> change(@PathVariable AccountRole role,
            @PathVariable RoleWritePolicy.Capability capability,
            @Valid @RequestBody RoleWritePolicy.Change change,Principal actor){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(policy.change(role,capability,change,actor.getName()));
    }

    @GetMapping("/api/auth/write-restrictions")
    ResponseEntity<Set<RoleWritePolicy.Capability>> restricted(JwtAuthenticationToken token){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(policy.blocked(token.getToken().getClaimAsString("scope")));
    }
}
