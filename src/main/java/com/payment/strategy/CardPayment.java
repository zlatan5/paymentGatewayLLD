package com.payment.strategy;

import com.payment.gateway.ChargeRequest;
import com.payment.gateway.PaymentGateway;
import com.payment.model.PaymentStatus;
import com.payment.model.Transaction;

import java.math.BigDecimal;

/**
 * Card se payment.
 *
 * PRODUCTION: card number aur CVV hamare server par aane hi nahi chahiye. Browser unhe seedha
 * gateway ko deta hai aur hamein ek token milta hai. Isse PCI DSS ka daayra chhota rehta hai.
 */
public class CardPayment implements PaymentStrategy {

    private static final BigDecimal CARD_LIMIT = new BigDecimal("200000");

    private final PaymentGateway gateway; // interface, StripeGateway nahi

    public CardPayment(PaymentGateway gateway) {
        this.gateway = gateway;
    }

    @Override
    public PaymentStatus pay(Transaction transaction) {
        // compareTo, equals nahi: equals() 10.0 aur 10.00 ko alag maanta hai
        if (transaction.getAmount().compareTo(CARD_LIMIT) > 0) {
            return PaymentStatus.FAILED; // gateway tak gaye hi nahi, paisa nahi kata
        }
        return gateway.charge(ChargeRequest.from(transaction));
    }
}
