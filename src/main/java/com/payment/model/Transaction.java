package com.payment.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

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
     * Sirf yahi badalta hai. Ise teen jagah se likha ja sakta hai: worker thread,
     * ReconciliationJob, aur aage chal kar webhook. Isliye AtomicReference.
     */
    private final AtomicReference<PaymentStatus> status = new AtomicReference<>(PaymentStatus.PENDING);

    public Transaction(Order order, PaymentMethod method) {
        this.transactionId = UUID.randomUUID().toString();
        this.orderId = order.orderId();
        this.amount = order.amount();
        this.method = method;
        this.createdAt = Instant.now();
    }

    /**
     * Chhota state machine: sirf PENDING -> SUCCESS ya PENDING -> FAILED.
     * compareAndSet atomic hai, to do threads saath aayein to ek hi jeetega.
     *
     * PRODUCTION: yahi kaam database mein
     * UPDATE ... SET status = ? WHERE id = ? AND status = 'PENDING'
     *
     * @return true agar isi call ne status badla
     */
    public boolean complete(PaymentStatus finalStatus) {
        if (finalStatus == PaymentStatus.PENDING) {
            throw new IllegalArgumentException("PENDING is not a final status");
        }
        return status.compareAndSet(PaymentStatus.PENDING, finalStatus);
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
        return status.get();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
