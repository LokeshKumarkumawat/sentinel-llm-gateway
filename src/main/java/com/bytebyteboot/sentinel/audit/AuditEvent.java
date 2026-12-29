package com.bytebyteboot.sentinel.audit;

import java.time.Instant;
import java.util.UUID;

/** Something that a security team may ask about later. "detail" must never hold personal data or prompt text. */
public record AuditEvent(UUID eventId, Instant at, String actor, String action, String detail) {}
