package com.crmnew.security;

import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/custom-roles")
class CustomRoleController {
    private final CustomRoleService roles;

    CustomRoleController(CustomRoleService roles) { this.roles = roles; }

    @GetMapping
    ResponseEntity<List<CustomRoleService.View>> list() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(roles.list());
    }

    @GetMapping("/options")
    ResponseEntity<List<CustomRoleService.Option>> options() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(roles.options());
    }

    @PostMapping
    ResponseEntity<CustomRoleService.View> create(@Valid @RequestBody CustomRoleService.Create input, Principal actor) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
            .body(roles.create(input, actor.getName()));
    }

    @PutMapping("/{id}")
    ResponseEntity<CustomRoleService.View> update(@PathVariable long id, @Valid @RequestBody CustomRoleService.Update input, Principal actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(roles.update(id, input, actor.getName()));
    }
}
