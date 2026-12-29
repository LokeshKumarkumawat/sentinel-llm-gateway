package com.bytebyteboot.sentinel.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.bytebyteboot.sentinel.api.ChatRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class DifficultyScorerTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final DifficultyScorer scorer = new DifficultyScorer();

    private DifficultyScorer.Difficulty score(String prompt) {
        ObjectNode body = json.createObjectNode();
        body.putArray("messages").addObject().put("role", "user").put("content", prompt);
        return scorer.score(new ChatRequest("auto", false, false, prompt.length() / 4, 1024, body));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Hi", "What is your refund policy?", "Translate 'good morning' to Hindi", "Write a birthday wish for my sister",
            "Summarize this in one line: the meeting moved to Friday", "What is Kafka?", "Compare tea and coffee",
            "Is 17 a prime number?"})
    void easy(String prompt) {
        assertThat(score(prompt).hard()).as(score(prompt).reason()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Design a rate limiter for 20 pods and compare two options",
            "Why does this fail?\n```java\nint x = null;\n```",
            "at com.shop.OrderService.save(OrderService.java:42) what is the root cause?",
            "Debug this and optimize it: SELECT * FROM orders WHERE lower(name) = 'x'",
            "Prove step by step that the square root of 2 is irrational",
            "Calculate the probability and analyze the risk"})
    void hard(String prompt) {
        assertThat(score(prompt).hard()).as(score(prompt).reason()).isTrue();
    }
}
