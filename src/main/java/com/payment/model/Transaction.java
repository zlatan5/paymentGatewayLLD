package com.payment.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Ek payment attempt ka record.
 *
 * Order aur Transaction alag kyun? Ek order par kai attempts ho sakte hain:
 * pehla UPI se fail hua, doosra Card se success. Order wahi rahega,
 * transactions do banenge.
 */
public class Transaction {

    private final String transactionId;
    private final String orderId;
    private final BigDecimal amount;
    private final PaymentMethod method;
    private final Instant createdAt;

    /**
     * Sirf yahi field badalta hai. Isse worker thread likhta hai aur caller ka
     * thread padhta hai. volatile ke bina caller ko purana PENDING dikh sakta hai.
     */
    private volatile PaymentStatus status;

    public Transaction(Order order, PaymentMethod method) {
        this.transactionId = UUID.randomUUID().toString();
        this.orderId = order.orderId();
        this.amount = order.amount();
        this.method = method;
        this.createdAt = Instant.now();
        this.status = PaymentStatus.PENDING; // har transaction yahin se shuru hota hai
    }

    public void updateStatus(PaymentStatus newStatus) {
        this.status = newStatus;
    }

    public String getTransactionId() {
        return transactionId;
    }

    public String getOrderId() {
        return orderId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public PaymentMethod getMethod() {
        return method;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
