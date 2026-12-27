package com.bytebyteboot.sentinel.provider;

import com.bytebyteboot.sentinel.usage.Usage;

/** What happened with one provider call. */
public record CallResult(Status status, Usage usage, Integer firstTokenMs) {

    public enum Status {
        OK,
        PROVIDER_ERROR,     // the provider failed before it sent any answer
        STREAM_BROKEN,      // the provider stopped in the middle of the answer
        APP_LEFT            // the app closed the connection early
    }

    public static final CallResult PROVIDER_FAILED = new CallResult(Status.PROVIDER_ERROR, Usage.NONE, null);
}

