package com.bytebyteboot.sentinel.routing;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Everything under "sentinel.routing:" in application.yml. */
@ConfigurationProperties("sentinel.routing")
public record RoutingProperties(
        Duration streamStartTimeout,
        Duration streamSilenceTimeout,
        Map<String, List<String>> fallbacks,
        List<SmartModel> smart) {

    /** A model name like "auto" that is really two models. */
    public record SmartModel(String name, String easy, String hard) {}
}
