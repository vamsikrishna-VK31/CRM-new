package com.crmnew.security;

import java.net.URI;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.stereotype.Component;

/** Deliberately offline. No discovery, user-info, redirects, URLs fetched or provider credentials. */
@Component
class SsoSandboxSettings {
    final String issuer;
    final String client;
    final NimbusJwtDecoder decoder;
    final String revision;

    SsoSandboxSettings(@Value("${crm.sso-sandbox.enabled:false}") boolean enabled,
                       @Value("${crm.sso-sandbox.issuer:}") String issuer,
                       @Value("${crm.sso-sandbox.client-id:}") String client,
                       @Value("${crm.sso-sandbox.public-key:}") String encodedKey) {
        this.issuer = issuer;
        this.client = client;
        if (!enabled) {
            decoder = null;
            revision = null;
            return;
        }
        try {
            URI uri = URI.create(issuer);
            if (!"http".equals(uri.getScheme()) || !"127.0.0.1".equals(uri.getHost())
                    || uri.getPort() < 1 || uri.getPort() > 65535 || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null || issuer.length() > 255
                    || !client.matches("[a-zA-Z0-9._-]{3,120}") || encodedKey.length() > 1800) {
                throw new IllegalArgumentException();
            }
            byte[] der = Base64.getDecoder().decode(encodedKey);
            RSAPublicKey key = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
            if (key.getModulus().bitLength() < 2048 || key.getModulus().bitLength() > 4096) throw new IllegalArgumentException();
            decoder = NimbusJwtDecoder.withPublicKey(key).signatureAlgorithm(SignatureAlgorithm.RS256).build();
            decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
            // Each sandbox process starts a new test session epoch. A prior session must not
            // become usable again after disabling and later re-enabling the same test settings.
            revision = sha256(java.util.UUID.randomUUID().toString());
        } catch (Exception invalid) {
            // Do not print or preserve input values from configuration.
            throw new IllegalArgumentException("Synthetic SSO requires a loopback issuer, client ID, and an RSA public key");
        }
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
