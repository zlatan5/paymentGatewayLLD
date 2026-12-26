package com.payment.gateway;

import com.payment.model.PaymentStatus;

import java.util.Optional;

/**
 * Bahar ke gateway (Stripe, Razorpay) aur hamare code ke beech ki deewar.
 * Do sawal, do interface:
 *   PaymentStrategy = user KAISE pay kar raha hai (card, UPI, wallet)
 *   PaymentGateway  = paisa KISKE through ja raha hai
 *
 * Gateway badalna ho to nayi class likho aur Main mein ek line badlo.
 * Strategies aur PaymentService ko pata bhi nahi chalega.
 *
 * Kaun call karta hai: strategies charge() ko, ReconciliationJob findStatus() ko.
 */
public interface PaymentGateway {

    /**
     * Ek hi idempotencyKey se kitni baar bhi bulao, paisa ek hi baar katna chahiye.
     *
     * @return SUCCESS, FAILED, ya PENDING agar gateway abhi khud wait kar raha hai
     *         (jaise UPI mein user ka PIN)
     * @throws GatewayTimeoutException jawab nahi aaya; paisa kata bhi ho sakta hai, nahi bhi
     */
    PaymentStatus charge(ChargeRequest request);

    /** @return gateway ke paas is key ka status; empty matlab use aisi koi request mili hi nahi */
    Optional<PaymentStatus> findStatus(String idempotencyKey);
}
