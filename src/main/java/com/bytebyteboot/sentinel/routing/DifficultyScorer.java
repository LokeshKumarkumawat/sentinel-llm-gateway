package com.bytebyteboot.sentinel.routing;

import com.bytebyteboot.sentinel.api.ChatRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Gives a prompt points for being hard. Simple rules on purpose: they are fast, free, and you can explain every choice. */
@Component
public class DifficultyScorer {

    private static final int HARD_FROM = 2;

    private static final Pattern CODE = Pattern.compile("```|\\bat [\\w.$]+\\([\\w]+\\.java:\\d+\\)|\\bpublic (class|static)\\b|\\bSELECT .+ FROM\\b");
    private static final Pattern THINKING = Pattern.compile(
            "\\b(prove|design|architect\\w*|debug|optimi[sz]e|refactor|analy[sz]e|compare|trade-?offs?|step by step|"
                    + "root cause|strategy|evaluate)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MATH = Pattern.compile("\\b(calculate|equation|integral|probability|derivative)\\b|\\d\\s*[*/^]\\s*\\d",
            Pattern.CASE_INSENSITIVE);

    public record Difficulty(int points, List<String> why) {
        public boolean hard() { return points >= HARD_FROM; }

        /** For the reports, for example "hard: code, thinking". */
        public String reason() {
            return (hard() ? "hard" : "easy") + (why.isEmpty() ? "" : ": " + String.join(", ", why));
        }
    }

    public Difficulty score(ChatRequest chat) {
        String question = lastUserText(chat.body().path("messages"));
        List<String> why = new ArrayList<>();
        int points = 0;
        if (chat.estimatedInputTokens() > 1_500) { points += 2; why.add("long"); }
        if (CODE.matcher(question).find()) { points += 2; why.add("code"); }
        if (chat.body().has("tools")) { points += 2; why.add("tools"); }
        long thinking = THINKING.matcher(question).results().map(m -> m.group().toLowerCase()).distinct().limit(2).count();
        if (thinking > 0) { points += (int) thinking; why.add("thinking"); }
        if (MATH.matcher(question).find()) { points += 1; why.add("math"); }
        if (question.chars().filter(c -> c == '?').count() >= 3) { points += 1; why.add("many questions"); }
        return new Difficulty(points, why);
    }

    private static String lastUserText(JsonNode messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            JsonNode message = messages.get(i);
            if (message.path("role").asString("").equals("user")) {
                JsonNode content = message.path("content");
                if (content.isString()) return content.stringValue();
                StringBuilder text = new StringBuilder();
                for (JsonNode part : content) text.append(part.path("text").asString("")).append(' ');
                return text.toString();
            }
        }
        return "";
    }
}
