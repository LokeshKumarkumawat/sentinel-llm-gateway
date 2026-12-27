package com.bytebyteboot.sentinel.usage;

/** Sent once a month when a team or an app reaches 80% of its budget. */
public record BudgetAlert(String scope, long scopeId, String month, long usedTokens, long limitTokens) {}

