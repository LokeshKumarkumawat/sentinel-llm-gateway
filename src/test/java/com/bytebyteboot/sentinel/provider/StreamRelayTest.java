package com.bytebyteboot.sentinel.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.bytebyteboot.sentinel.privacy.Mask;
import com.bytebyteboot.sentinel.privacy.PiiMasker;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class StreamRelayTest {

    private static final String HELLO = "data: {\"choices\":[{\"delta\":{\"content\":\"Hello\"}}]}\n\n";
    private static final String USAGE =
            "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":7,\"completion_tokens\":2,\"total_tokens\":30}}\n\n";
    private static final String DONE = "data: [DONE]\n\n";

    private final JsonMapper json = JsonMapper.builder().build();
    private final StreamRelay relay = new StreamRelay(json);
    private Mask mask = Mask.nothing();
    private final ByteArrayOutputStream app = new ByteArrayOutputStream();

    private CallResult run(String providerText, OutputStream out, boolean appWantsUsage) {
        var provider = new ByteArrayInputStream(providerText.getBytes(StandardCharsets.UTF_8));
        return relay.relay(provider, out, 10, appWantsUsage, mask, System.nanoTime());
    }

    @Test
    void usesTheRealNumbersOfTheProviderAndCountsHiddenThinking() {
        CallResult result = run(HELLO + USAGE + DONE, app, false);

        assertThat(result.status()).isEqualTo(CallResult.Status.OK);
        assertThat(result.usage().inputTokens()).isEqualTo(7);
        assertThat(result.usage().outputTokens()).isEqualTo(23);     // 30 total - 7 input, not just 2
        assertThat(result.usage().estimated()).isFalse();
        assertThat(result.firstTokenMs()).isNotNull();
    }

    @Test
    void hidesTheUsageChunkUnlessTheAppAskedForIt() {
        run(HELLO + USAGE + DONE, app, false);
        assertThat(app.toString(StandardCharsets.UTF_8)).isEqualTo(HELLO + DONE);

        app.reset();
        run(HELLO + USAGE + DONE, app, true);
        assertThat(app.toString(StandardCharsets.UTF_8)).isEqualTo(HELLO + USAGE + DONE);
    }

    @Test
    void estimatesAndTellsTheAppWhenTheProviderStopsInTheMiddle() {
        CallResult result = run(HELLO, app, false);

        assertThat(result.status()).isEqualTo(CallResult.Status.STREAM_BROKEN);
        assertThat(result.usage().inputTokens()).isEqualTo(10);
        assertThat(result.usage().outputTokens()).isEqualTo(2);      // "Hello" = 5 letters, about 2 tokens
        assertThat(result.usage().estimated()).isTrue();
        assertThat(app.toString(StandardCharsets.UTF_8)).contains("stream_broken");
    }

    @Test
    void stillBillsWhenTheAppLeaves() {
        OutputStream closedConnection = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("Broken pipe");
            }
        };
        CallResult result = run(HELLO + HELLO + DONE, closedConnection, false);

        assertThat(result.status()).isEqualTo(CallResult.Status.APP_LEFT);
        assertThat(result.usage().total()).isGreaterThan(0);
    }

    /** The hard case: the provider cuts the placeholders into pieces, also inside a tool call. */
    @Test
    void putsHiddenValuesBackWhenTheProviderCutsThem() {
        ObjectNode body = (ObjectNode) json.readTree(
                "{\"messages\":[{\"role\":\"user\",\"content\":\"I am asha@example.com, 98765 43210\"}]}");
        mask = new PiiMasker().mask(body);

        run("""
                data: {"choices":[{"delta":{"content":"Hi [EMA"}}]}

                data: {"choices":[{"delta":{"content":"IL_1], is ["}}]}

                data: {"choices":[{"delta":{"content":"PHONE_1] right?"}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"call","arguments":"{\\"to\\":\\"[PHON"}}]}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"E_1]\\"}"}}]}}]}

                data: [DONE]
                """, app, false);

        StringBuilder text = new StringBuilder();
        StringBuilder arguments = new StringBuilder();
        for (String line : app.toString(StandardCharsets.UTF_8).split("\n")) {
            if (!line.startsWith("data: {")) continue;
            var delta = json.readTree(line.substring(6)).path("choices").path(0).path("delta");
            text.append(delta.path("content").asString(""));
            arguments.append(delta.path("tool_calls").path(0).path("function").path("arguments").asString(""));
        }
        assertThat(text.toString()).isEqualTo("Hi asha@example.com, is 98765 43210 right?");
        assertThat(arguments.toString()).isEqualTo("{\"to\":\"98765 43210\"}");
    }
}
