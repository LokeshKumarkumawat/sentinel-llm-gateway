package com.bytebyteboot.sentinel.config;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Everything under "sentinel:" in application.yml. */
@ConfigurationProperties("sentinel")
public record SentinelProperties(
        String adminToken,
        int defaultMaxTokens,
        int maxTokensCap,
        int maxBodyBytes,
        int expectedPods,
        Duration providerTimeout,
        Map<String, Provider> providers,
        List<Model> models) {

    public record Provider(String baseUrl, String apiKey) {}

    public record Model(String name, String provider, String upstreamModel) {}
}

