package com.payment.service;

import com.payment.log.TransactionLog;
import com.payment.model.Order;
import com.payment.model.PaymentMethod;
import com.payment.model.PaymentStatus;
import com.payment.model.Transaction;
import com.payment.strategy.PaymentStrategy;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Poore flow ka manager. Khud payment karna nahi jaanta, sirf kaam baant-ta hai.
 *
 * Flow:
 *   Main -> initiatePayment()            [caller ka thread]
 *             1. map se strategy
 *             2. putIfAbsent: is order ka payment pehle se hai to wahi lautao
 *             3. executor ko kaam do, CompletableFuture turant lautao
 *        -> process()                    [pool ka worker thread]
 *             4. PENDING transaction save
 *             5. strategy.pay(order)
 *             6. SUCCESS / FAILED update
 *        -> finish()                     [wahi worker thread]
 *             7. FAILED ho to order ko retry ke liye chhod do
 *             8. future complete, caller ka thenAccept() chalta hai
 */
public class PaymentService {

    private static final Logger LOGGER = Logger.getLogger(PaymentService.class.getName());

    private final Map<PaymentMethod, PaymentStrategy> strategies;
    private final TransactionLog log;
    private final ExecutorService executor;

    /**
     * orderId -> us order ka payment. Double charge yahi map rokta hai.
     * TransactionLog se ye kaam nahi hota, kyunki uski key transactionId hai
     * aur har request ki transactionId nayi hoti hai.
     */
    private final Map<String, CompletableFuture<Transaction>> paymentsByOrder = new ConcurrentHashMap<>();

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
     *
     * Ek hi order ki doosri request naya payment shuru nahi karti, use pehli wali ka
     * hi result milta hai, chahe doosri request mein method alag ho.
     */
    public CompletableFuture<Transaction> initiatePayment(Order order, PaymentMethod method) {
        PaymentStrategy strategy = strategies.get(method);
        if (strategy == null) {
            // galat input yahin rok do, thread pool tak jaane ki zaroorat nahi
            throw new IllegalArgumentException("Unsupported payment method: " + method);
        }

        // putIfAbsent atomic hai: do threads saath aayein to bhi sirf ek ko null milega.
        // containsKey() phir put() likhte to dono threads beech mein ghus sakte the.
        CompletableFuture<Transaction> payment = new CompletableFuture<>();
        CompletableFuture<Transaction> existing = paymentsByOrder.putIfAbsent(order.orderId(), payment);
        if (existing != null) {
            LOGGER.info(() -> "Duplicate order=" + order.orderId() + ", returning existing payment");
            return existing.copy();
        }

        LOGGER.info(() -> "Accepted  order=" + order.orderId() + " method=" + method
                + " [" + Thread.currentThread().getName() + "]");

        try {
            // Agla step: process(), lekin worker thread par. Apna executor dena zaroori hai,
            // warna kaam JVM ke common pool par jaata hai.
            CompletableFuture.supplyAsync(() -> process(order, method, strategy), executor)
                    .whenComplete((transaction, error) -> finish(order, payment, transaction, error));
        } catch (RejectedExecutionException e) {
            // Pool band hai, payment shuru hi nahi hua. Order ko atka mat chhodo.
            paymentsByOrder.remove(order.orderId(), payment);
            payment.completeExceptionally(e);
            throw e;
        }

        // copy() isliye ki ek caller cancel() kare to doosre caller ka future na bigde
        return payment.copy();
    }

    private void finish(Order order, CompletableFuture<Transaction> payment,
                        Transaction transaction, Throwable error) {
        if (error != null) {
            payment.completeExceptionally(error);
            return;
        }
        if (transaction.getStatus() == PaymentStatus.FAILED) {
            // Saaf mana hua, paisa nahi kata. User dobara try kar sakta hai.
            // complete() se PEHLE remove, taaki result milte hi retry kaam kare.
            paymentsByOrder.remove(order.orderId(), payment);
        }
        payment.complete(transaction);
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
            // Exception ka matlab "fail" nahi, "pata nahi" hai: timeout se pehle paisa kat
            // chuka ho sakta hai. FAILED karte to retry khul jaata aur double charge ho
            // sakta tha. Isliye PENDING rehne do, jab tak gateway se verify na ho.
            LOGGER.log(Level.WARNING, "Outcome unknown for order=" + order.orderId(), e);
            return transaction;
        }

        // Map mein isi object ka reference hai, isliye dobara save() nahi chahiye
        transaction.updateStatus(result);
        logStatus(transaction);
        return transaction; // yahi object finish() ko milta hai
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
