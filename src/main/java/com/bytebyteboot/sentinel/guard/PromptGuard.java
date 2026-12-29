package com.bytebyteboot.sentinel.guard;

import com.bytebyteboot.sentinel.api.ChatRequest;
import com.bytebyteboot.sentinel.auth.Caller;
import com.bytebyteboot.sentinel.privacy.Mask;
import com.bytebyteboot.sentinel.privacy.PiiMasker;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Everything we do to a prompt before it may leave the company. Step 8 adds more to this class. */
@Component
public class PromptGuard {

    private final PiiMasker masker;

    public PromptGuard(PiiMasker masker) {
        this.masker = masker;
    }

    /** Hides personal data in the request and returns what was hidden. */
    public Mask check(Caller caller, UUID requestId, ChatRequest chat) {
        return caller.maskPii() ? masker.mask(chat.body()) : Mask.nothing();
    }
}
