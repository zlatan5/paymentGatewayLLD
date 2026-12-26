package com.payment.model;

import java.math.BigDecimal;

/**
 * "Kis cheez ke paise dene hain" - bas itna hi batata hai.
 * Order ko nahi pata ki payment Card se hoga ya UPI se.
 *
 * record isliye: saare fields final hote hain, to kai threads
 * ek hi Order ko bina lock ke padh sakte hain.
 *
 * amount BigDecimal hai, double nahi: double mein 0.1 + 0.2 = 0.30000000000000004
 * aata hai, aur paison mein aisi galti nahi chalti.
 */
public record Order(String orderId, String userId, BigDecimal amount) {

    public Order {
        if (orderId == null || orderId.isBlank()) {
            throw new IllegalArgumentException("orderId is required");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be greater than zero");
        }
    }
}
