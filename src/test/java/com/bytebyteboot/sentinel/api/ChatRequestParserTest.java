package com.bytebyteboot.sentinel.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bytebyteboot.sentinel.api.exception.GatewayException;
import com.bytebyteboot.sentinel.config.SentinelProperties;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ChatRequestParserTest {

    private final SentinelProperties config = new SentinelProperties(
            "token", 1024, 8192, 1_000_000, 1, Duration.ofSeconds(60), Map.of(), List.of());
    private final ChatRequestParser parser = new ChatRequestParser(JsonMapper.builder().build(), config);

    private ChatRequest parse(String extraFields) {
        String body = "{\"model\":\"m\",\"messages\":[{\"role\":\"user\",\"content\":\"hello you\"}]" + extraFields + "}";
        return parser.parse(body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void addsALimitWhenTheAppSendsNone() {
        ChatRequest chat = parse("");
        assertThat(chat.maxOutputTokens()).isEqualTo(1024);
        assertThat(chat.body().get("max_tokens").intValue()).isEqualTo(1024);
    }

    @Test
    void cutsALimitThatIsTooHighAndKeepsTheFieldName() {
        ChatRequest chat = parse(",\"max_completion_tokens\":999999");
        assertThat(chat.body().get("max_completion_tokens").intValue()).isEqualTo(8192);
        assertThat(chat.body().has("max_tokens")).isFalse();
    }

    @Test
    void asksTheProviderForUsageInAStream() {
        ChatRequest chat = parse(",\"stream\":true");
        assertThat(chat.appWantsUsage()).isFalse();
        assertThat(chat.body().path("stream_options").path("include_usage").booleanValue()).isTrue();
    }

    @Test
    void refusesBadRequests() {
        assertThatThrownBy(() -> parser.parse("{oops".getBytes())).isInstanceOf(GatewayException.class);
        assertThatThrownBy(() -> parser.parse("{\"model\":\"m\"}".getBytes())).hasMessageContaining("messages");
        assertThatThrownBy(() -> parse(",\"n\":5")).hasMessageContaining("n = 1");
    }
}


