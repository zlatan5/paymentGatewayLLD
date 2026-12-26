package com.payment;

import com.payment.log.TransactionLog;
import com.payment.model.Order;
import com.payment.model.PaymentMethod;
import com.payment.model.Transaction;
import com.payment.service.PaymentService;
import com.payment.strategy.CardPayment;
import com.payment.strategy.PaymentStrategy;
import com.payment.strategy.UpiPayment;
import com.payment.strategy.WalletPayment;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Demo. Padhna yahin se shuru karo, phir PaymentService.initiatePayment() par jao. */
public class Main {

    public static void main(String[] args) throws InterruptedException, ExecutionException {
        // Ek line ka log format: time message
        System.setProperty("java.util.logging.SimpleFormatter.format", "%1$tT.%1$tL %5$s%n");

        // Step 1: kaunse method ke liye kaunsi strategy. Naya method yahin register hoga.
        Map<PaymentMethod, PaymentStrategy> strategies = Map.of(
                PaymentMethod.CARD, new CardPayment(),
                PaymentMethod.UPI, new UpiPayment(),
                PaymentMethod.WALLET, new WalletPayment());

        // Step 2: 3 threads, yaani ek waqt par 3 payments. Chautha queue mein rukega.
        ExecutorService executor = Executors.newFixedThreadPool(3);
        PaymentService service = new PaymentService(strategies, new TransactionLog(), executor);

        try {
            // Step 3: chaaron requests turant submit. Yahan koi wait nahi hota.
            List<Future<Transaction>> futures = List.of(
                    service.initiatePayment(order("ORD-1", "500"), PaymentMethod.UPI),
                    service.initiatePayment(order("ORD-2", "25000"), PaymentMethod.CARD),
                    service.initiatePayment(order("ORD-3", "1200"), PaymentMethod.WALLET),
                    service.initiatePayment(order("ORD-4", "9000"), PaymentMethod.WALLET)); // balance se zyada

            // Step 4: ab result lo. get() tab tak rukta hai jab tak wo payment poora na ho.
            for (Future<Transaction> future : futures) {
                Transaction t = future.get();
                System.out.printf("RESULT %s -> %s%n",
                        t.getOrderId(), service.getStatus(t.getTransactionId()));
            }
        } finally {
            // Step 5: pool band karo, warna program khatam nahi hoga
            executor.shutdown();
        }
    }

    private static Order order(String orderId, String amount) {
        return new Order(orderId, "user-1", new BigDecimal(amount));
    }
}
