package com.bytebyteboot.sentinel.api.exception;


/** Any reason we refuse or fail a call. ErrorHandler turns it into JSON the OpenAI SDKs understand. */
public class GatewayException extends RuntimeException {

    private final int status;
    private final String code;
    private final long retryAfterSeconds;

    public GatewayException(int status, String code, String message) {
        this(status, code, message, 0);
    }

    public GatewayException(int status, String code, String message, long retryAfterSeconds) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public int status() { return status; }
    public String code() { return code; }
    public long retryAfterSeconds() { return retryAfterSeconds; }
}