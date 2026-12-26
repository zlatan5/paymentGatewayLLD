package com.payment.gateway;

import com.payment.model.PaymentStatus;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SIMULATED. Koi network call nahi hoti, Stripe ka SDK bhi nahi hai.
 *
 * Kuch amounts par khaas behaviour, taaki failure demo mein dikh sakein:
 *   402 -> card decline
 *   408 -> paisa kata, par pehla jawab raste mein kho gaya
 *   504 -> paisa kata, par jawab kabhi nahi aata
 *
 * PRODUCTION: yahan HTTP client hoga, connect aur read timeout ke saath, aur key
 * "Idempotency-Key" header mein jaayegi. API key secrets manager se aayegi, code se nahi.
 */
public class StripeGateway implements PaymentGateway {

    private static final BigDecimal DECLINED = new BigDecimal("402");
    private static final BigDecimal FIRST_RESPONSE_LOST = new BigDecimal("408");
    private static final BigDecimal EVERY_RESPONSE_LOST = new BigDecimal("504");

    /** Gateway ki apni yaaddasht: kaunsi key par kya nateeja diya tha. */
    private final Map<String, PaymentStatus> resultsByKey = new ConcurrentHashMap<>();

    @Override
    public PaymentStatus charge(ChargeRequest request) {
        simulateNetwork();

        PaymentStatus outcome = is(request, DECLINED) ? PaymentStatus.FAILED : PaymentStatus.SUCCESS;
        PaymentStatus earlier = resultsByKey.putIfAbsent(request.idempotencyKey(), outcome);
        boolean firstCall = earlier == null;

        if (is(request, EVERY_RESPONSE_LOST) || (firstCall && is(request, FIRST_RESPONSE_LOST))) {
            throw new GatewayTimeoutException("No response for " + request.idempotencyKey());
        }
        return firstCall ? outcome : earlier;
    }

    @Override
    public Optional<PaymentStatus> findStatus(String idempotencyKey) {
        return Optional.ofNullable(resultsByKey.get(idempotencyKey));
    }

    private static boolean is(ChargeRequest request, BigDecimal testAmount) {
        return request.amount().compareTo(testAmount) == 0;
    }

    private static void simulateNetwork() {
        try {
            Thread.sleep(150);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // flag wapas set karo, warna pool ko pata nahi chalega
            throw new GatewayTimeoutException("Interrupted while calling gateway");
        }
    }
}
