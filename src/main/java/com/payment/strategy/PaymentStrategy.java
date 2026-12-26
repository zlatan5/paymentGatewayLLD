package com.payment.strategy;

import com.payment.model.PaymentStatus;
import com.payment.model.Transaction;

/**
 * Strategy pattern ka contract: jo bhi payment method hoga, use pay() dena hi hoga.
 *
 * Iske bina PaymentService mein if (CARD) ... else if (UPI) ... likhna padta, aur
 * har naye method par wahi class kholni padti. Ab naya method = nayi class.
 *
 * Kaun call karta hai: PaymentService.process()
 * Call kahan jaati hai: apne niyam check karke PaymentGateway.charge()
 *
 * Ek hi strategy object ko kai threads saath mein use karte hain, isliye
 * implementation mein per-payment data field ban kar nahi rehna chahiye.
 */
public interface PaymentStrategy {

    /** @return SUCCESS, FAILED, ya PENDING agar gateway ka final jawab baaki hai */
    PaymentStatus pay(Transaction transaction);
}
