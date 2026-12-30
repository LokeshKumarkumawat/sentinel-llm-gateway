package com.bytebyteboot.sentinel.api.exception;

import java.util.Map;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import com.bytebyteboot.sentinel.metrics.GatewayMetrics;

/** Every error leaves in the same shape as an OpenAI error, so every OpenAI SDK can read it. */
@RestControllerAdvice
public class ErrorHandler {

    private final GatewayMetrics metrics;

    public ErrorHandler(GatewayMetrics metrics) {
        this.metrics = metrics;
    }

    @ExceptionHandler(GatewayException.class)
    public ResponseEntity<Map<String, Object>> refused(GatewayException e) {
        metrics.refused(e.code());
        return error(e.status(), e.code(), e.getMessage(), e.retryAfterSeconds());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> badData(DataIntegrityViolationException e) {
        return error(409, "conflict", "This name already exists, or a value is not allowed.", 0);
    }

    @ExceptionHandler(DataAccessResourceFailureException.class)
    public ResponseEntity<Map<String, Object>> databaseDown(DataAccessResourceFailureException e) {
        return error(503, "database_unavailable", "The gateway cannot reach its database.", 5);
    }

    private static ResponseEntity<Map<String, Object>> error(int status, String code, String message, long retryAfter) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON);
        if (retryAfter > 0) {
            response.header("Retry-After", String.valueOf(retryAfter));
        }
        return response.body(Map.of("error", Map.of("message", message, "type", "sentinel_error", "code", code)));
    }
}