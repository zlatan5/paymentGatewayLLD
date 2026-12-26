package com.payment.service;

import com.payment.log.TransactionLog;
import com.payment.model.Order;
import com.payment.model.PaymentMethod;
import com.payment.model.PaymentStatus;
import com.payment.model.Transaction;
import com.payment.strategy.PaymentStrategy;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Poore flow ka manager. Khud payment karna nahi jaanta, sirf kaam baant-ta hai.
 *
 * Flow:
 *   Main -> initiatePayment()            [caller ka thread]
 *             1. map se strategy
 *             2. executor ko kaam do, Future turant lautao
 *        -> process()                    [pool ka worker thread]
 *             3. PENDING transaction save
 *             4. strategy.pay(order)
 *             5. SUCCESS / FAILED update
 *   Main -> future.get()                 [caller result ke liye rukta hai]
 */
public class PaymentService {

    private static final Logger LOGGER = Logger.getLogger(PaymentService.class.getName());

    private final Map<PaymentMethod, PaymentStrategy> strategies;
    private final TransactionLog log;
    private final ExecutorService executor;

    /**
     * Teeno cheezein bahar se aati hain (dependency injection). Isliye test mein
     * nakli strategy de sakte hain, aur naya method jodne par ye class nahi badalti.
     * Executor jisne banaya, band bhi wahi karega.
     */
    public PaymentService(Map<PaymentMethod, PaymentStrategy> strategies,
                          TransactionLog log,
                          ExecutorService executor) {
        this.strategies = Map.copyOf(strategies); // baad mein koi bahar se map na badal de
        this.log = log;
        this.executor = executor;
    }

    /**
     * Entry point. Payment poora hone ka wait nahi karta.
     * Future ek raseed hai: result baad mein future.get() se milega.
     */
    public Future<Transaction> initiatePayment(Order order, PaymentMethod method) {
        PaymentStrategy strategy = strategies.get(method);
        if (strategy == null) {
            // galat input yahin rok do, thread pool tak jaane ki zaroorat nahi
            throw new IllegalArgumentException("Unsupported payment method: " + method);
        }

        LOGGER.info(() -> "Accepted  order=" + order.orderId() + " method=" + method
                + " [" + Thread.currentThread().getName() + "]");

        // Agla step: process(), lekin kisi worker thread par
        return executor.submit(() -> process(order, method, strategy));
    }

    /** Ye method worker thread par chalta hai. */
    private Transaction process(Order order, PaymentMethod method, PaymentStrategy strategy) {
        Transaction transaction = new Transaction(order, method);

        // pay() se PEHLE save: beech mein kuch toota to bhi attempt ka record rahega
        log.save(transaction);
        logStatus(transaction);

        PaymentStatus result;
        try {
            // Polymorphism: strategy CardPayment hai ya UpiPayment, yahan pata nahi hota
            result = strategy.pay(order);
        } catch (RuntimeException e) {
            // Transaction ko PENDING mein latka nahi chhodna.
            // Asli gateway mein timeout ka matlab "fail" nahi hota, wahan verify karna padega.
            LOGGER.log(Level.WARNING, "Strategy threw for order=" + order.orderId(), e);
            result = PaymentStatus.FAILED;
        }

        // Map mein isi object ka reference hai, isliye dobara save() nahi chahiye
        transaction.updateStatus(result);
        logStatus(transaction);
        return transaction; // yahi object future.get() se bahar niklega
    }

    public PaymentStatus getStatus(String transactionId) {
        Transaction transaction = log.findById(transactionId);
        if (transaction == null) {
            throw new IllegalArgumentException("Unknown transaction: " + transactionId);
        }
        return transaction.getStatus();
    }

    private void logStatus(Transaction t) {
        LOGGER.info(() -> String.format("%-9s order=%s method=%s amount=%s txn=%s [%s]",
                t.getStatus(), t.getOrderId(), t.getMethod(), t.getAmount(), t.getTransactionId(),
                Thread.currentThread().getName()));
    }
}
