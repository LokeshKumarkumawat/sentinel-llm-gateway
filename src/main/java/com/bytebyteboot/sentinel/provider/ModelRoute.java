package com.bytebyteboot.sentinel.provider;

/** Where a model name leads: which provider, which address, which key, and the provider's own model name. */
public record ModelRoute(String provider, String baseUrl, String apiKey, String upstreamModel) {}


