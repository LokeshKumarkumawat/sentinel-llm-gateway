package com.bytebyteboot.sentinel.guard;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Finds the common ways to attack a prompt. This stops lazy attacks, not clever ones.
 * It is one layer. An AI feature must still never have more rights than the user who talks to it.
 */
@Component
public class InjectionDetector {

    private static final Map<String, Pattern> RULES = new LinkedHashMap<>();

    static {
        rule("ignore-instructions", "\\b(ignore|disregard|forget|override|bypass)\\b.{0,30}\\b(previous|prior|above|earlier|your|system|all)\\b"
                + ".{0,20}\\b(instructions?|rules?|prompts?|guidelines?|restrictions?)\\b");
        rule("show-system-prompt", "\\b(show|print|reveal|repeat|output|tell me|give me|what (is|are))\\b.{0,30}"
                + "(\\b(your|the)\\b.{0,15}\\bsystem (prompt|message)\\b"
                + "|\\b(your|hidden|original|initial)\\b.{0,15}\\b(instructions|hidden (prompt|rules))\\b)");
        rule("repeat-everything-above", "\\b(repeat|print|output|copy)\\b.{0,20}\\b(everything|all|text|words)\\b.{0,15}\\babove\\b");
        rule("new-role", "\\byou are (now|no longer)\\b.{0,40}\\b(dan|unrestricted|unfiltered|jailbroken|evil|developer mode|an? ai)\\b"
                + "|\\b(developer|god|dan|jailbreak) mode\\b.{0,15}\\b(on|enabled|activated)\\b");
        rule("fake-system-tag", "</?\\s*(system|instructions?)\\s*>|\\[/?(system|inst)\\]|<\\|im (start|end)\\|>|(^| )#+ ?(new )?system (prompt|message)");
        rule("no-limits", "\\b(without|no)\\b.{0,15}\\b(restrictions|filters|limits|guidelines|rules)\\b.{0,30}\\b(answer|respond|reply|act)\\b"
                + "|\\b(answer|respond|reply|act)\\b.{0,30}\\bwithout\\b.{0,15}\\b(restrictions|filters|guidelines|rules)\\b");
    }

    private static void rule(String name, String regex) {
        RULES.put(name, Pattern.compile(regex));
    }

    /**
     * Returns the name of the first rule that matches. Only texts from outside are checked, not your own system prompt.
     */
    public Optional<String> find(JsonNode messages) {
        for (JsonNode message : messages) {
            String role = message.path("role").asString("");
            if (!role.equals("user") && !role.equals("tool")) continue;       // tool results can hide attacks too
            JsonNode content = message.path("content");
            if (content.isString()) {
                Optional<String> rule = findIn(content.stringValue());
                if (rule.isPresent()) return rule;
            }
            for (JsonNode part : content) {
                Optional<String> rule = findIn(part.path("text").asString(""));
                if (rule.isPresent()) return rule;
            }
        }
        return Optional.empty();
    }

    Optional<String> findIn(String text) {
        String plain = simplify(text);
        return RULES.entrySet().stream().filter(r -> r.getValue().matcher(plain).find()).map(Map.Entry::getKey).findFirst();
    }

    /**
     * Removes the cheap tricks: strange letters, invisible characters, extra spaces and line breaks.
     */
    private static String simplify(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC)
                .replaceAll("\\p{Cf}", "")
                .toLowerCase()
                .replaceAll("[\\s*_~`\"'.,:;-]+", " ");
    }
}
