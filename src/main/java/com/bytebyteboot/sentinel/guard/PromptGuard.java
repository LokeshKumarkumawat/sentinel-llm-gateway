package com.bytebyteboot.sentinel.guard;

import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.audit.AuditLog;
import com.bytebyteboot.sentinel.api.ChatRequest;
import com.bytebyteboot.sentinel.auth.Caller;
import com.bytebyteboot.sentinel.privacy.Mask;
import com.bytebyteboot.sentinel.privacy.PiiMasker;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Everything we do to a prompt before it may leave the company. */
@Component
public class PromptGuard {

    private final PiiMasker masker;
    private final InjectionDetector detector;
    private final AuditLog audit;

    public PromptGuard(PiiMasker masker, InjectionDetector detector, AuditLog audit) {
        this.masker = masker;
        this.detector = detector;
        this.audit = audit;
    }

    /** Blocks attacks, hides personal data, and writes both into the audit log. Returns what was hidden. */
    public Mask check(Caller caller, UUID requestId, ChatRequest chat) {
        String actor = "app:" + caller.appId();
        if (!caller.injectionMode().equals("OFF")) {
            detector.find(chat.body().path("messages")).ifPresent(rule -> {
                boolean block = caller.injectionMode().equals("BLOCK");
                audit.record(actor, block ? "PROMPT_BLOCKED" : "PROMPT_FLAGGED", "rule=" + rule + " request=" + requestId);
                if (block) {
                    // Do not say which rule it was. That would help the attacker to try again.
                    throw new GatewayException(400, "prompt_blocked", "This prompt looks like an attack and was not sent.");
                }
            });
        }
        if (!caller.maskPii()) {
            return Mask.nothing();
        }
        Mask mask = masker.mask(chat.body());
        if (!mask.isEmpty()) {
            audit.record(actor, "PII_MASKED", mask + " request=" + requestId);
        }
        return mask;
    }
}