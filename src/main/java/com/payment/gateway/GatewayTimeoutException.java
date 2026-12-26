package com.payment.gateway;

/** Gateway ka jawab nahi aaya. Iska matlab "fail" nahi, "pata nahi" hai. */
@SuppressWarnings("serial")
public class GatewayTimeoutException extends RuntimeException {

    public GatewayTimeoutException(String message) {
        super(message);
    }
}
