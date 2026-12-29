package com.bytebyteboot.sentinel.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class PiiMaskerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String[] SENTENCES = {
            "Hi, my number is %s, please call me.", "Customer details: %s", "%s wants a refund.", "Send the invoice to %s today",
            "Name: Asha\nContact: %s\nCity: Jaipur", "मेरा नंबर %s है, मुझे कॉल करो", "{\"value\":\"%s\"}", "Is (%s) correct?",
            "Update %s and also check order 48213", "a,b,%s,c"};

    private final PiiMasker masker = new PiiMasker();
    private final Random random = new Random(42);            // the same 500 prompts in every run

    /**
     * The number to publish in your README: 500 prompts, 0 leaks.
     */
    @Test
    void fiveHundredPromptsWithoutOneLeak() {
        List<String> leaks = new ArrayList<>();
        int values = 0;
        for (int i = 0; i < 500; i++) {
            StringBuilder prompt = new StringBuilder();
            StringBuilder expected = new StringBuilder();
            for (int k = 0; k <= random.nextInt(3); k++) {
                String sentence = SENTENCES[random.nextInt(SENTENCES.length)] + " ";
                prompt.append(sentence.replace("%s", secret(random.nextInt(5))));
                expected.append(sentence.replace("%s", "#"));
                values++;
            }
            Mask mask = new Mask(prompt.toString());
            String hidden = masker.hide(prompt.toString(), mask);
            // Strict: nothing of a value may stay, not even two digits, and nothing else may change.
            if (!Mask.PLACEHOLDER.matcher(hidden).replaceAll("#").contentEquals(expected)) leaks.add(hidden);
            assertThat(mask.restore(hidden)).isEqualTo(prompt.toString());      // and every value comes back
        }
        System.out.println("PII test: 500 prompts, " + values + " values, " + leaks.size() + " leaks");
        assertThat(leaks).isEmpty();
    }

    @Test
    void leavesNormalTextAlone() {
        for (String text : List.of("Order 48213 costs 1,299 rupees", "Java 21 came out in September 2023", "Call 100 or 112",
                "The build took 1735209600 ms", "Version 10.1.63 of Tomcat", "What is 123456789012 divided by 7?",
                "PIN code 302001", "Ask @asha in the team chat", "ISBN 978-3-16-148410-0", "The date is 2026-12-26 17:30",
                "Error at 192.168.10.25:8080", "Invoice INV-2026-000123")) {
            assertThat(masker.hide(text, new Mask(text))).isEqualTo(text);
        }
    }

    @Test
    void masksEveryPartOfARequestAndTellsTheModel() {
        ObjectNode body = (ObjectNode) JSON.readTree("""
                {"model":"m","user":"ravi@example.com","messages":[
                  {"role":"user","content":"I am ravi@example.com, 98765 43210"},
                  {"role":"user","content":[{"type":"text","text":"PAN ABCPE1234F"},{"type":"image_url","image_url":{"url":"data:9876543210"}}]},
                  {"role":"tool","tool_call_id":"9876543210","content":"{\\"phone\\":\\"+91-9876543210\\"}"}]}""");
        Mask mask = masker.mask(body);

        assertThat(body.toString()).doesNotContain("ravi@example.com", "98765 43210", "ABCPE1234F", "+91-9876543210");
        assertThat(body.toString()).contains("data:9876543210", "\"tool_call_id\":\"9876543210\"");      // not human text
        assertThat(body.path("user").stringValue()).isEqualTo("[EMAIL_1]");                                 // same value, same name
        assertThat(body.path("messages").get(1).path("content").stringValue()).contains("[EMAIL_1]", "[PHONE_1]");
        assertThat(body.path("messages").get(0).path("content").stringValue()).contains("copy it exactly");
        assertThat(mask.toString()).isEqualTo("EMAIL x1, PAN x1, PHONE x2");
    }

    @Test
    void doesNotMixUpAPlaceholderThatTheUserTyped() {
        String prompt = "What does [PHONE_1] mean? My number is 9876543210";
        Mask mask = new Mask(prompt);
        String hidden = masker.hide(prompt, mask);
        assertThat(hidden).contains("[PHONE_1]", "[PHONE_2]");
        assertThat(mask.restore("[PHONE_1] and [phone_2]")).isEqualTo("[PHONE_1] and 9876543210");
    }

    // ---- makes values that look real but belong to nobody ----

    private String secret(int kind) {
        return switch (kind) {
            case 0 ->
                    pick("asha", "ravi.kumar", "m_iyer", "dev+test", "x") + random.nextInt(1000) + "@" + pick("example.com", "mail.example.co.in", "sub.example.org");
            case 1 -> phone();
            case 2 -> {
                String pan = letters(3) + pick("P", "C", "H", "F") + letters(1) + digits(4) + letters(1);
                yield random.nextInt(4) == 0 ? pan.toLowerCase() : pan;
            }
            case 3 -> grouped(withCheckDigit((2 + random.nextInt(8)) + digits(10), false));
            default -> grouped(withCheckDigit(pick("4", "51", "6521", "37").concat(digits(20)).substring(0, 15), true));
        };
    }

    private String phone() {
        String n = (6 + random.nextInt(4)) + digits(9);
        String spaced = n.substring(0, 5) + " " + n.substring(5);
        String hindi = n.chars().mapToObj(c -> String.valueOf((char) ('०' + c - '0'))).reduce("", String::concat);
        return pick(n, spaced, "+91 " + spaced, "+91-" + n, "+91" + n, "0" + n, "91" + n, "(+91) " + spaced.replace(' ', '-'),
                n.substring(0, 3) + "-" + n.substring(3, 6) + "-" + n.substring(6), n.substring(0, 5) + "\u00A0" + n.substring(5),
                hindi, "+1 415 555 " + digits(4), "+44 20 7946 " + digits(4));
    }

    /**
     * Adds the last digit that makes the number valid.
     */
    private static String withCheckDigit(String start, boolean card) {
        for (int d = 0; d < 10; d++) {
            if (card ? CheckDigits.luhn(start + d) : CheckDigits.verhoeff(start + d)) return start + d;
        }
        throw new IllegalStateException();
    }

    private String grouped(String number) {
        String separator = pick("", " ", "-");
        return number.replaceAll("(\\d{4})(?=\\d)", "$1" + separator);
    }

    private String pick(String... options) {
        return options[random.nextInt(options.length)];
    }

    private String digits(int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) text.append(random.nextInt(10));
        return text.toString();
    }

    private String letters(int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) text.append((char) ('A' + random.nextInt(26)));
        return text.toString();
    }
}
