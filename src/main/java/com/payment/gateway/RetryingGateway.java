package com.payment.gateway;

import com.payment.model.PaymentStatus;

import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;

/**
 * Decorator pattern: kisi bhi gateway ke upar retry chadha deta hai.
 * Khud bhi PaymentGateway hai, isliye strategies ko fark nahi dikhta, aur
 * Stripe ya Razorpay dono ke liye retry ek hi baar likhna pada.
 *
 * Sirf timeout par retry. FAILED ek saaf jawab hai, use dobara poochhne ka matlab nahi.
 * Retry safe tabhi hai jab har baar WAHI idempotencyKey jaaye.
 *
 * PRODUCTION: iske saath circuit breaker (jaise Resilience4j), taaki gateway down ho to
 * hamare saare threads intezaar mein na phans jaayein.
 */
public class RetryingGateway implements PaymentGateway {

    private static final Logger LOGGER = Logger.getLogger(RetryingGateway.class.getName());

    private final PaymentGateway delegate;
    private final int maxAttempts;
    private final long baseDelayMillis;

    public RetryingGateway(PaymentGateway delegate, int maxAttempts, long baseDelayMillis) {
        if (maxAttempts < 1 || baseDelayMillis < 1) {
            throw new IllegalArgumentException("maxAttempts and baseDelayMillis must be at least 1");
        }
        this.delegate = delegate;
        this.maxAttempts = maxAttempts;
        this.baseDelayMillis = baseDelayMillis;
    }

    @Override
    public PaymentStatus charge(ChargeRequest request) {
        for (int attempt = 1; ; attempt++) {
            try {
                return delegate.charge(request); // request wahi, key wahi
            } catch (GatewayTimeoutException e) {
                if (attempt == maxAttempts) {
                    throw e; // ab ReconciliationJob pata karega
                }
                LOGGER.warning("Timeout   txn=" + request.idempotencyKey() + " attempt=" + attempt + ", retrying");
                backOff(attempt, e);
            }
        }
    }

    @Override
    public Optional<PaymentStatus> findStatus(String idempotencyKey) {
        return delegate.findStatus(idempotencyKey);
    }

    /** 1x, 2x, 4x... plus thoda random, taaki saare clients ek saath gateway par na toot padein. */
    private void backOff(int attempt, GatewayTimeoutException cause) {
        long delay = baseDelayMillis << (attempt - 1);
        try {
            Thread.sleep(delay + ThreadLocalRandom.current().nextLong(baseDelayMillis));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw cause;
        }
    }
}
