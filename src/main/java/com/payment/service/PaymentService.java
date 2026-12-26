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
 *             5. strategy.pay() -> RetryingGateway -> StripeGateway
 *             6. settle(): SUCCESS / FAILED likho, FAILED ho to order ko retry ke liye chhodo
 *             7. future complete, caller ka thenAccept() chalta hai
 *
 * Gateway ka jawab na aaye to transaction PENDING rehta hai aur baad mein
 *   ReconciliationJob.run() -> settle()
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
     *
     * Idempotency do jagah hai: yahan ek order par do attempts nahi bante, aur
     * ChargeRequest ki key se ek attempt ke retries mein paisa do baar nahi katta.
     *
     * PRODUCTION: ye map ek hi server ki memory mein hai. Do pods hon to dono ka apna map hoga,
     * isliye database mein unique constraint chahiye.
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
                    .whenComplete((transaction, error) -> {
                        if (error != null) {
                            payment.completeExceptionally(error);
                        } else {
                            payment.complete(transaction);
                        }
                    });
        } catch (RejectedExecutionException e) {
            // Pool band hai ya uski queue bhar gayi. Payment shuru hi nahi hua. Order ko atka mat chhodo.
            paymentsByOrder.remove(order.orderId(), payment);
            payment.completeExceptionally(e);
            throw e;
        }

        // copy() isliye ki ek caller cancel() kare to doosre caller ka future na bigde
        return payment.copy();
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
            result = strategy.pay(transaction);
        } catch (RuntimeException e) {
            // Exception ka matlab "fail" nahi, "pata nahi" hai: timeout se pehle paisa kat
            // chuka ho sakta hai. FAILED karte to retry khul jaata aur double charge ho
            // sakta tha. Isliye PENDING rehne do, jab tak gateway se verify na ho.
            LOGGER.warning("Unknown   order=" + order.orderId() + " stays PENDING: " + e);
            return transaction;
        }

        settle(transaction.getTransactionId(), result);
        return transaction;
    }

    /**
     * Final nateeja likhne ki EK hi jagah, chahe wo gateway ke jawab se aaye ya
     * ReconciliationJob se. Webhook handler bhi yahin aayega.
     * Wahi nateeja do baar aaye to doosri baar kuch nahi hota.
     */
    public void settle(String transactionId, PaymentStatus result) {
        Transaction transaction = find(transactionId);
        if (result == PaymentStatus.PENDING) {
            return; // gateway khud abhi wait kar raha hai
        }
        if (!transaction.complete(result)) {
            if (transaction.getStatus() != result) {
                // Paise ka record chupchaap nahi badalte. Insaan ko dekhna hoga.
                LOGGER.severe("Conflict  txn=" + transactionId + " is " + transaction.getStatus()
                        + " but gateway says " + result);
            }
            return;
        }
        logStatus(transaction);
        if (result == PaymentStatus.FAILED) {
            // Saaf mana hua, paisa nahi kata. User dobara try kar sakta hai.
            paymentsByOrder.remove(transaction.getOrderId());
        }
    }

    public PaymentStatus getStatus(String transactionId) {
        return find(transactionId).getStatus();
    }

    private Transaction find(String transactionId) {
        Transaction transaction = log.findById(transactionId);
        if (transaction == null) {
            throw new IllegalArgumentException("Unknown transaction: " + transactionId);
        }
        return transaction;
    }

    private void logStatus(Transaction t) {
        LOGGER.info(() -> String.format("%-9s order=%s method=%s amount=%s txn=%s [%s]",
                t.getStatus(), t.getOrderId(), t.getMethod(), t.getAmount(), t.getTransactionId(),
                Thread.currentThread().getName()));
    }
}
