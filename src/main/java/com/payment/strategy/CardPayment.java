package com.payment.strategy;

import com.payment.model.Order;
import com.payment.model.PaymentStatus;

import java.math.BigDecimal;

/**
 * Card se payment. Asli system mein yahan gateway (jaise Stripe) ko call jaati.
 * Abhi bank ka jawab ek limit se simulate kiya hai.
 */
public class CardPayment implements PaymentStrategy {

    private static final BigDecimal CARD_LIMIT = new BigDecimal("200000");

    @Override
    public PaymentStatus pay(Order order) {
        SimulatedDelay.of(300);

        // BigDecimal ko compareTo se compare karte hain: equals() 10.0 aur 10.00 ko alag maanta hai
        return order.amount().compareTo(CARD_LIMIT) <= 0
                ? PaymentStatus.SUCCESS
                : PaymentStatus.FAILED;
    }
}
