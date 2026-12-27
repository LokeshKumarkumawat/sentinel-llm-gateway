package com.bytebyteboot.sentinel.admission;

import com.bytebyteboot.sentinel.auth.Caller;
import java.util.List;

/** Tokens we set aside for one call. "held" is false when Redis was down and nothing was reserved. */
public record Reservation(Caller caller, String month, boolean held, List<String> settleKeys) {}

