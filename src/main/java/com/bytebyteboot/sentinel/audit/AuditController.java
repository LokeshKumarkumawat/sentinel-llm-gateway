package com.bytebyteboot.sentinel.audit;

import com.bytebyteboot.sentinel.admin.AdminAuth;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AuditController {

    private final AuditStore store;
    private final AdminAuth auth;

    public AuditController(AuditStore store, AdminAuth auth) {
        this.store = store;
        this.auth = auth;
    }

    @GetMapping("/admin/audit/verify")
    public AuditStore.Check verify(@RequestHeader(name = "X-Admin-Token", required = false) String token) {
        auth.check(token);
        return store.verify();
    }
}
