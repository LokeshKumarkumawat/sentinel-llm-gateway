package com.bytebyteboot.sentinel.privacy;

import java.util.regex.Pattern;

/** The kinds of personal data we hide. The order matters: the first type that matches wins. */
public enum PiiType {

    EMAIL("(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]{1,64}@(?:[A-Za-z0-9-]{1,63}\\.){1,8}[A-Za-z]{2,24}") {
        @Override
        boolean isReal(String match) { return true; }
    },

    /** Written in groups of four: always hide it. Written as one long number: only with a correct check digit. */
    CARD("(?<![\\d+])\\d(?:[ -]?\\d){12,18}(?!\\d)") {
        @Override
        boolean isReal(String match) { return match.matches("\\d{4}([ -]\\d{4}){3}") || CheckDigits.luhn(digits(match)); }
    },

    AADHAAR("(?<![\\d+])[2-9]\\d{3}[ -]?\\d{4}[ -]?\\d{4}(?!\\d)") {
        @Override
        boolean isReal(String match) { return match.matches("\\d{4}[ -]\\d{4}[ -]\\d{4}") || CheckDigits.verhoeff(digits(match)); }
    },

    /** Five letters, four digits, one letter. The fourth letter says who owns it: P is a person, C is a company. */
    PAN("(?i)(?<![A-Z0-9])[A-Z]{3}[ABCFGHJLPT][A-Z]\\d{4}[A-Z](?![A-Z0-9])") {
        @Override
        boolean isReal(String match) { return true; }
    },

    /** Indian mobile numbers in every usual form, and foreign numbers that start with +. */
    PHONE("(?<![\\d.])(?:(?:\\((?:\\+|00)?91\\)|(?:\\+|00)?91)[ .-]{0,2}|0)?[6-9](?:[ .-]?\\d){9}(?!\\d)"
            + "|(?<![\\d+])\\+[1-9]\\d{0,2}(?:[ .()-]{0,2}\\d){7,12}(?!\\d)") {
        @Override
        boolean isReal(String match) { return true; }
    };

    private final Pattern pattern;

    PiiType(String regex) {
        this.pattern = Pattern.compile(regex);
    }

    Pattern pattern() { return pattern; }

    /** The pattern found something. Is it the real thing? */
    abstract boolean isReal(String match);

    private static String digits(String text) { return text.replaceAll("\\D", ""); }
}
