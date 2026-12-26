package com.payment.gateway;

import com.payment.model.PaymentMethod;
import com.payment.model.Transaction;

import java.math.BigDecimal;

/**
 * Gateway ko bheja jaane wala data.
 *
 * idempotencyKey = transactionId. orderId kyun nahi? FAILED ke baad user dobara try kare
 * to wo naya attempt hai. orderId bhejte to gateway purana FAILED hi lauta deta.
 * Ek attempt ke andar ke retries mein transactionId wahi rehti hai, isliye double charge nahi hota.
 */
public record ChargeRequest(String idempotencyKey, String orderId, BigDecimal amount, PaymentMethod method) {

    public static ChargeRequest from(Transaction t) {
        return new ChargeRequest(t.getTransactionId(), t.getOrderId(), t.getAmount(), t.getMethod());
    }
}
