package com.bytebyteboot.sentinel.audit;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Writes down every change through the admin API, also the refused ones. A new admin endpoint cannot forget it. */
@Component
public class AdminAuditFilter extends OncePerRequestFilter {

    private final AuditLog audit;

    public AdminAuditFilter(AuditLog audit) {
        this.audit = audit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/admin/") || request.getMethod().equals("GET");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } finally {
            audit.record("admin", request.getMethod() + " " + request.getRequestURI(),
                    "status=" + response.getStatus() + " from=" + request.getRemoteAddr());
        }
    }
}
