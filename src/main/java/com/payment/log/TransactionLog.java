package com.payment.log;

import com.payment.model.PaymentStatus;
import com.payment.model.Transaction;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Database ki jagah in-memory store. App band hui to data gaya.
 *
 * ConcurrentHashMap isliye ki kai worker threads ek saath save() karte hain.
 * Normal HashMap mein aisa karne par entries kho sakti hain.
 *
 * PRODUCTION: PostgreSQL table, transaction_id primary key ke saath.
 *
 * Dhyan do: thread-safe map double charge NAHI rokta. Key transactionId hai, aur
 * ek hi order ki do requests ki transactionId alag hoti hai, to dono save ho jaayengi.
 * Wo kaam PaymentService ka paymentsByOrder map karta hai.
 */
public class TransactionLog {

    private final Map<String, Transaction> transactions = new ConcurrentHashMap<>();

    public void save(Transaction transaction) {
        transactions.put(transaction.getTransactionId(), transaction);
    }

    /** @return transaction, ya null agar id nahi mili */
    public Transaction findById(String id) {
        return transactions.get(id);
    }

    /** ReconciliationJob ke liye: jinka nateeja abhi pata nahi. */
    public List<Transaction> findPending() {
        return transactions.values().stream()
                .filter(t -> t.getStatus() == PaymentStatus.PENDING)
                .toList();
    }
}
