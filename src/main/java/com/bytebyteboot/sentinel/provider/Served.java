package com.bytebyteboot.sentinel.provider;

/** The result of a call, and which provider really answered. */
public record Served(CallResult call, ModelRoute route, boolean switched) {}
