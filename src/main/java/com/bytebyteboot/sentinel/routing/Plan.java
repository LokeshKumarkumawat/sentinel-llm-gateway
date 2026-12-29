package com.bytebyteboot.sentinel.routing;

import com.bytebyteboot.sentinel.provider.ModelRoute;
import java.util.List;

/** Which model to try first, which ones to try after it, and why. */
public record Plan(List<ModelRoute> routes, String reason) {}
