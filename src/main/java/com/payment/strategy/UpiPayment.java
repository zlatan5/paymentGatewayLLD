package com.payment.strategy;

import com.payment.gateway.ChargeRequest;
import com.payment.gateway.PaymentGateway;
import com.payment.model.PaymentStatus;
import com.payment.model.Transaction;

import java.math.BigDecimal;

/**
 * UPI se payment. Demo ke liye per-transaction limit rakhi hai.
 *
 * PRODUCTION: user apne app mein PIN daalta hai, isliye gateway pehle PENDING lautata hai
 * aur final jawab baad mein webhook se aata hai.
 */
public class UpiPayment implements PaymentStrategy {

    private static final BigDecimal UPI_LIMIT = new BigDecimal("100000");

    private final PaymentGateway gateway; // interface, StripeGateway nahi

    public UpiPayment(PaymentGateway gateway) {
        this.gateway = gateway;
    }

    @Override
    public PaymentStatus pay(Transaction transaction) {
        if (transaction.getAmount().compareTo(UPI_LIMIT) > 0) {
            return PaymentStatus.FAILED; // gateway tak gaye hi nahi, paisa nahi kata
        }
        return gateway.charge(ChargeRequest.from(transaction));
    }
}
