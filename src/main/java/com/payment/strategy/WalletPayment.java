package com.payment.strategy;

import com.payment.model.Order;
import com.payment.model.PaymentStatus;

import java.math.BigDecimal;

/**
 * Wallet se payment. Demo mein har payment ke liye 5000 ka fixed balance maana hai.
 * Balance ghat-ta nahi hai; asli wallet mein check aur debit ek atomic step hona chahiye.
 */
public class WalletPayment implements PaymentStrategy {

    private static final BigDecimal WALLET_BALANCE = new BigDecimal("5000");

    @Override
    public PaymentStatus pay(Order order) {
        SimulatedDelay.of(100);

        return order.amount().compareTo(WALLET_BALANCE) <= 0
                ? PaymentStatus.SUCCESS
                : PaymentStatus.FAILED;
    }
}
