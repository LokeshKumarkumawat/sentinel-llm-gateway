package com.bytebyteboot.sentinel.cache;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The second check of the cache. An embedding says "enable" and "disable" are nearly the same.
 * Here, two questions are the same only if they ask in the same way about the same words and numbers.
 */
public final class SameQuestion {

    /**
     * Words that do not change what is asked. Everything else is important, also "not", "off", "when" and "should".
     */
    private static final Set<String> FILLER = Set.of(("a an the is are was were be been do does did can could would will shall may "
            + "i me my we us our you your it its this that these there and to of in for at as by please tell explain show give describe "
            + "want need like know about what how which step way help have has hi hello thank just simply exactly command").split(" "));

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private static final Pattern ASKS_HOW = Pattern.compile("\\b(how|steps?|way|command)\\b");
    private static final Pattern ASKS_WHAT = Pattern.compile("\\b(what|which|explain|describe|tell)\\b");
    private static final Pattern MINE = Pattern.compile("\\bmy\\b");
    private static final Pattern YOURS = Pattern.compile("\\byour\\b");

    private enum Kind {HOW, WHAT, YES_OR_NO}

    private SameQuestion() {
    }

    public static boolean check(String first, String second) {
        String a = simplify(first);
        String b = simplify(second);
        List<String> wordsA = importantWords(a);
        List<String> wordsB = importantWords(b);
        if (wordsA.isEmpty() || kind(a) != kind(b) || oneMineOneYours(a, b) || oneMineOneYours(b, a)) {
            return false;
        }
        return wordsA.equals(wordsB);       // same words in the same order: "USD to INR" is not "INR to USD"
    }

    private static String simplify(String text) {
        return text.toLowerCase().replace("what should i do", "how").replaceAll("n['’]t\\b", " not").replace("cannot", "can not");
    }

    /**
     * "What is a refund?" and "How do I refund?" have the same words, but want different answers.
     */
    private static Kind kind(String text) {
        if (ASKS_HOW.matcher(text).find()) return Kind.HOW;
        return ASKS_WHAT.matcher(text).find() ? Kind.WHAT : Kind.YES_OR_NO;
    }

    /**
     * "What is my address?" and "What is your address?"
     */
    private static boolean oneMineOneYours(String a, String b) {
        return MINE.matcher(a).find() && !YOURS.matcher(a).find() && YOURS.matcher(b).find() && !MINE.matcher(b).find();
    }

    private static List<String> importantWords(String text) {
        List<String> words = new ArrayList<>();
        Matcher word = WORD.matcher(text);
        while (word.find()) {
            String w = word.group();
            if (w.length() > 3 && w.endsWith("s") && !w.endsWith("ss")) {
                w = w.substring(0, w.length() - 1);                 // orders = order
            }
            if (!FILLER.contains(w)) {
                words.add(w);
            }
        }
        return words;
    }
}
