package com.payment.strategy;

import com.payment.model.Order;
import com.payment.model.PaymentStatus;

import java.math.BigDecimal;

/**
 * UPI se payment. Asli flow mein user apne UPI app mein PIN daal kar approve karta hai.
 * Yahan demo ke liye per-transaction limit rakhi hai.
 */
public class UpiPayment implements PaymentStrategy {

    private static final BigDecimal UPI_LIMIT = new BigDecimal("100000");

    @Override
    public PaymentStatus pay(Order order) {
        SimulatedDelay.of(200);

        return order.amount().compareTo(UPI_LIMIT) <= 0
                ? PaymentStatus.SUCCESS
                : PaymentStatus.FAILED;
    }
}
