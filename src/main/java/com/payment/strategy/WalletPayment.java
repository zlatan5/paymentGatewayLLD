package com.payment.strategy;

import com.payment.gateway.ChargeRequest;
import com.payment.gateway.PaymentGateway;
import com.payment.model.PaymentStatus;
import com.payment.model.Transaction;

import java.math.BigDecimal;

/**
 * Wallet se payment. Demo mein har payment ke liye 5000 ka fixed balance maana hai.
 *
 * PRODUCTION: balance check aur debit ek hi atomic step hona chahiye, warna do payments
 * saath mein wahi balance kharch kar sakti hain.
 */
public class WalletPayment implements PaymentStrategy {

    private static final BigDecimal WALLET_BALANCE = new BigDecimal("5000");

    private final PaymentGateway gateway; // interface, StripeGateway nahi

    public WalletPayment(PaymentGateway gateway) {
        this.gateway = gateway;
    }

    @Override
    public PaymentStatus pay(Transaction transaction) {
        if (transaction.getAmount().compareTo(WALLET_BALANCE) > 0) {
            return PaymentStatus.FAILED; // gateway tak gaye hi nahi, paisa nahi kata
        }
        return gateway.charge(ChargeRequest.from(transaction));
    }
}
