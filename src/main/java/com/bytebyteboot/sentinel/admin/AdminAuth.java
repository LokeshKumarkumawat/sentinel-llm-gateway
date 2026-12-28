package com.bytebyteboot.sentinel.admin;

import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.config.SentinelProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.stereotype.Component;

/** Checks the admin token. In its own class now, because the audit API needs it too. */
@Component
public class AdminAuth {

    private final byte[] adminToken;

    public AdminAuth(SentinelProperties config) {
        if (config.adminToken() == null || config.adminToken().length() < 20) {
            throw new IllegalStateException("SENTINEL_ADMIN_TOKEN must have at least 20 characters");
        }
        this.adminToken = config.adminToken().getBytes(StandardCharsets.UTF_8);
    }

    public void check(String token) {
        // isEqual always takes the same time, so an attacker cannot guess the token letter by letter.
        if (token == null || !MessageDigest.isEqual(adminToken, token.getBytes(StandardCharsets.UTF_8))) {
            throw new GatewayException(401, "invalid_admin_token", "Wrong or missing X-Admin-Token.");
        }
    }
}
