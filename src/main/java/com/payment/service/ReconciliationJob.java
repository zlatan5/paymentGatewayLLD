package com.payment.service;

import com.payment.gateway.PaymentGateway;
import com.payment.log.TransactionLog;
import com.payment.model.PaymentStatus;
import com.payment.model.Transaction;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.logging.Logger;

/**
 * PENDING mein atke payments ka nateeja gateway se poochhta hai.
 * Ye dobara charge NAHI karta, sirf poochhta hai.
 *
 * PRODUCTION: har kuch minute mein chalega (jaise Kubernetes CronJob). Webhook aane par bhi
 * ye chahiye, kyunki webhook kho sakta hai.
 */
public class ReconciliationJob implements Runnable {

    private static final Logger LOGGER = Logger.getLogger(ReconciliationJob.class.getName());

    private final TransactionLog log;
    private final PaymentGateway gateway;
    private final PaymentService service;
    private final Duration minimumAge;

    /** @param minimumAge itne naye transactions ko mat chhedo, wo abhi chal rahe honge */
    public ReconciliationJob(TransactionLog log, PaymentGateway gateway,
                             PaymentService service, Duration minimumAge) {
        this.log = log;
        this.gateway = gateway;
        this.service = service;
        this.minimumAge = minimumAge;
    }

    @Override
    public void run() {
        Instant cutoff = Instant.now().minus(minimumAge);
        for (Transaction transaction : log.findPending()) {
            if (transaction.getCreatedAt().isAfter(cutoff)) {
                continue;
            }
            try {
                reconcile(transaction.getTransactionId());
            } catch (RuntimeException e) {
                // Ek transaction ki galti se baaki nahi rukne chahiye
                LOGGER.warning("Reconcile failed txn=" + transaction.getTransactionId() + ": " + e);
            }
        }
    }

    private void reconcile(String transactionId) {
        Optional<PaymentStatus> status = gateway.findStatus(transactionId);
        if (status.isPresent()) {
            service.settle(transactionId, status.get());
        } else {
            // Request shayad pahunchi hi nahi, par abhi raste mein bhi ho sakti hai.
            // Kitni der baad FAILED maanna hai, ye business ka faisla hai.
            LOGGER.warning("Gateway has no record of txn=" + transactionId + ", leaving it PENDING");
        }
    }
}
