package com.payment.model;

/**
 * Transaction ka lifecycle: PENDING -> SUCCESS ya PENDING -> FAILED.
 * PENDING ka matlab "abhi pata nahi": payment chal raha hai, ya gateway ka jawab nahi aaya.
 * SUCCESS aur FAILED final hain, wahan se status dobara nahi badalta.
 */
public enum PaymentStatus {
    PENDING,
    SUCCESS,
    FAILED
}
