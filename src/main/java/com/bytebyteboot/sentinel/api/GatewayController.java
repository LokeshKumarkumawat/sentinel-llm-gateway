package com.bytebyteboot.sentinel.api;

import com.bytebyteboot.sentinel.auth.ApiKeyService;
import com.bytebyteboot.sentinel.config.SentinelProperties;
import com.bytebyteboot.sentinel.provider.CallResult;
import com.bytebyteboot.sentinel.provider.ChatProxy;
import com.bytebyteboot.sentinel.provider.ModelCatalog;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** First version. No budgets and no bill yet. Step 7 replaces this file. */
@RestController
public class GatewayController {

    private static final Logger log = LoggerFactory.getLogger(GatewayController.class);

    private final ApiKeyService apiKeys;
    private final ChatRequestParser parser;
    private final ModelCatalog models;
    private final ChatProxy proxy;
    private final int maxBodyBytes;

    public GatewayController(ApiKeyService apiKeys, ChatRequestParser parser, ModelCatalog models,
                             ChatProxy proxy, SentinelProperties config) {
        this.apiKeys = apiKeys;
        this.parser = parser;
        this.models = models;
        this.proxy = proxy;
        this.maxBodyBytes = config.maxBodyBytes();
    }

    @PostMapping("/v1/chat/completions")
    public void chat(HttpServletRequest request, HttpServletResponse response) throws IOException {
        apiKeys.authenticate(request.getHeader("Authorization"));
        ChatRequest chat = parser.parse(request.getInputStream().readNBytes(maxBodyBytes));
        CallResult result = proxy.call(models.route(chat.model()), chat, response);
        log.info("Call finished: {}", result);
    }
}

