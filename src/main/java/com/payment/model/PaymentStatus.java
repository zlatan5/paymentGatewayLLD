package com.payment.model;

/**
 * Transaction ka lifecycle: PENDING -> SUCCESS ya PENDING -> FAILED.
 * SUCCESS aur FAILED final hain, wahan se status dobara nahi badalta.
 */
public enum PaymentStatus {
    PENDING,
    SUCCESS,
    FAILED
}
