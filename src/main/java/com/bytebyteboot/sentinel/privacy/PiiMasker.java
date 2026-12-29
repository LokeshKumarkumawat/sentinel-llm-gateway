package com.bytebyteboot.sentinel.privacy;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Replaces personal data with placeholders like [PHONE_1] before a prompt leaves the company. */
@Component
public class PiiMasker {

    /** Fields that hold technical values, ids or file data, not human text. */
    private static final Set<String> SKIP = Set.of("model", "role", "type", "id", "tool_call_id", "url", "data", "file_data");

    private static final String NOTE = "Text like [PHONE_1] or [EMAIL_1] stands for a real value that is hidden from you. "
            + "Use it like the real value and copy it exactly, with the brackets.";

    private record Hit(int end, PiiType type) {}

    /** Changes the request in place and returns what was hidden. */
    public Mask mask(ObjectNode body) {
        Mask mask = new Mask(body.toString());
        JsonText.change(body, SKIP, text -> hide(text, mask));
        if (!mask.isEmpty() && body.get("messages") instanceof ArrayNode messages) {
            addNote(messages);
        }
        return mask;
    }

    /** Puts the real values back into a complete answer. */
    public void restore(JsonNode answer, Mask mask) {
        JsonText.change(answer, Set.of(), mask::restore);
    }

    String hide(String text, Mask mask) {
        String plain = simplify(text);                       // same length, so positions fit both texts
        TreeMap<Integer, Hit> hits = new TreeMap<>();
        for (PiiType type : PiiType.values()) {
            Matcher found = type.pattern().matcher(plain);
            while (found.find()) {
                if (type.isReal(found.group()) && isFree(hits, found.start(), found.end())) {
                    hits.put(found.start(), new Hit(found.end(), type));
                }
            }
        }
        if (hits.isEmpty()) {
            return text;
        }
        StringBuilder result = new StringBuilder();
        int position = 0;
        for (Map.Entry<Integer, Hit> hit : hits.entrySet()) {
            int end = hit.getValue().end();
            result.append(text, position, hit.getKey());
            result.append(mask.hide(hit.getValue().type(), text.substring(hit.getKey(), end)));
            position = end;
        }
        return result.append(text, position, text.length()).toString();
    }

    private static boolean isFree(TreeMap<Integer, Hit> hits, int start, int end) {
        Map.Entry<Integer, Hit> before = hits.lowerEntry(end);
        return before == null || before.getValue().end() <= start;
    }

    /** Hindi digits become 0-9. Special spaces, dashes and invisible characters become normal ones. */
    private static String simplify(String text) {
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            char c = chars[i];
            if (c < 128) continue;
            if (Character.isDigit(c)) chars[i] = (char) ('0' + Character.digit(c, 10));
            else if (Character.getType(c) == Character.DASH_PUNCTUATION) chars[i] = '-';
            else if (Character.isSpaceChar(c) || Character.getType(c) == Character.FORMAT) chars[i] = ' ';
            else if (c == '\uFF20') chars[i] = '@';
        }
        return new String(chars);
    }

    private static void addNote(ArrayNode messages) {
        if (messages.get(0) instanceof ObjectNode first && first.path("role").asString("").equals("system")
                && first.path("content").isString()) {
            first.put("content", first.get("content").stringValue() + "\n\n" + NOTE);
        } else {
            messages.insertObject(0).put("role", "system").put("content", NOTE);
        }
    }
}
