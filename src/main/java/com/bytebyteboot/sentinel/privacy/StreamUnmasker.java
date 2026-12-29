package com.bytebyteboot.sentinel.privacy;

import java.util.regex.Pattern;

/**
 * Puts real values back into a stream. The provider can send "[PHO" now and "NE_1]" later,
 * so we keep the end of the text back while it could still become a placeholder.
 */
public final class StreamUnmasker {

    /** The start of something like [PHONE_12], still without the closing bracket. */
    private static final Pattern UNFINISHED = Pattern.compile("\\[[A-Za-z]{0,8}(_\\d{0,4})?");

    private final Mask mask;
    private String kept = "";

    public StreamUnmasker(Mask mask) {
        this.mask = mask;
    }

    /** Takes the next piece and returns what is safe to send now. This can be an empty text. */
    public String push(String piece) {
        String text = kept + piece;
        kept = "";
        int bracket = text.lastIndexOf('[');
        if (bracket >= 0 && UNFINISHED.matcher(text.substring(bracket)).matches()) {
            kept = text.substring(bracket);
            text = text.substring(0, bracket);
        }
        return mask.restore(text);
    }

    /** The answer is finished: returns the rest. */
    public String finish() {
        String rest = kept;
        kept = "";
        return rest;
    }
}
