package com.bytebyteboot.sentinel.privacy;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The hidden values of one call. It lives only in memory, and only until the call ends. */
public final class Mask {

    static final Pattern PLACEHOLDER = Pattern.compile(
            "\\[(" + Arrays.stream(PiiType.values()).map(Enum::name).collect(Collectors.joining("|")) + ")_(\\d{1,4})]",
            Pattern.CASE_INSENSITIVE);

    private final String prompt;
    private final Map<String, String> placeholderOf = new HashMap<>();
    private final Map<String, String> valueOf = new HashMap<>();
    private final Map<PiiType, Integer> counts = new EnumMap<>(PiiType.class);
    private final Map<PiiType, Integer> lastNumber = new EnumMap<>(PiiType.class);

    /** The prompt is needed only to avoid a placeholder that the user typed by hand. */
    Mask(String prompt) {
        this.prompt = prompt;
    }

    public static Mask nothing() {
        return new Mask("");
    }

    /** The same value always gets the same placeholder, so the model still sees that two values are equal. */
    String hide(PiiType type, String value) {
        return placeholderOf.computeIfAbsent(value, v -> {
            String placeholder;
            do {
                placeholder = "[" + type + "_" + lastNumber.merge(type, 1, Integer::sum) + "]";
            } while (prompt.contains(placeholder));
            valueOf.put(placeholder, v);
            counts.merge(type, 1, Integer::sum);
            return placeholder;
        });
    }

    /** Puts the real values back. Placeholders that we did not make stay as they are. */
    public String restore(String text) {
        if (isEmpty() || text.indexOf('[') < 0) {
            return text;
        }
        return PLACEHOLDER.matcher(text).replaceAll(m ->
                Matcher.quoteReplacement(valueOf.getOrDefault(m.group().toUpperCase(), m.group())));
    }

    public boolean isEmpty() { return valueOf.isEmpty(); }

    public int size() { return valueOf.size(); }

    /** Safe for logs: types and numbers, never the values. */
    @Override
    public String toString() {
        return counts.entrySet().stream().map(e -> e.getKey() + " x" + e.getValue()).collect(Collectors.joining(", "));
    }
}
