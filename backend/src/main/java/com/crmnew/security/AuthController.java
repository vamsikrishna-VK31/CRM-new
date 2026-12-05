package com.crmnew.security;
import java.time.Instant;
import java.util.Map;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.*;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
@RestController @RequestMapping("/api/auth") public class AuthController {
 private final UserDetailsService users; private final PasswordEncoder passwords; private final JwtEncoder encoder;
 public AuthController(UserDetailsService users,PasswordEncoder passwords,JwtEncoder encoder){this.users=users;this.passwords=passwords;this.encoder=encoder;}
 public record Login(@NotBlank String username,@NotBlank String password){}
 @PostMapping("/login") public Map<String,String> login(@Valid @RequestBody Login input){UserDetails user;try{user=users.loadUserByUsername(input.username());}catch(UsernameNotFoundException e){throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);} if(!passwords.matches(input.password(),user.getPassword()))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);Instant now=Instant.now();var claims=JwtClaimsSet.builder().subject(user.getUsername()).issuedAt(now).expiresAt(now.plusSeconds(1800)).claim("scope","admin").build();return Map.of("token",encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),claims)).getTokenValue());}
}
