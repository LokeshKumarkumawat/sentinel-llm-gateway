package com.bytebyteboot.sentinel.provider;

/** The result of a call, which provider really answered, and how long we waited for providers. */
public record Served(CallResult call, ModelRoute route, boolean switched, long providerNanos) {

    public Served(CallResult call, ModelRoute route, boolean switched) {
        this(call, route, switched, 0);
    }
}