package com.payment;

import com.payment.gateway.PaymentGateway;
import com.payment.gateway.RetryingGateway;
import com.payment.gateway.StripeGateway;
import com.payment.log.TransactionLog;
import com.payment.model.Order;
import com.payment.model.PaymentMethod;
import com.payment.model.Transaction;
import com.payment.service.PaymentService;
import com.payment.service.ReconciliationJob;
import com.payment.strategy.CardPayment;
import com.payment.strategy.PaymentStrategy;
import com.payment.strategy.UpiPayment;
import com.payment.strategy.WalletPayment;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Demo. Padhna yahin se shuru karo, phir PaymentService.initiatePayment() par jao. */
public class Main {

    public static void main(String[] args) throws InterruptedException {
        // Ek line ka log format: time message
        System.setProperty("java.util.logging.SimpleFormatter.format", "%1$tT.%1$tL %5$s%n");

        // Step 1: gateway. Razorpay lagana ho to sirf new StripeGateway() badlega.
        PaymentGateway gateway = new RetryingGateway(new StripeGateway(), 3, 50);

        // Step 2: kaunse method ke liye kaunsi strategy. Naya method yahin register hoga.
        Map<PaymentMethod, PaymentStrategy> strategies = Map.of(
                PaymentMethod.CARD, new CardPayment(gateway),
                PaymentMethod.UPI, new UpiPayment(gateway),
                PaymentMethod.WALLET, new WalletPayment(gateway));

        // Step 3: 3 threads, aur queue mein zyada se zyada 100. newFixedThreadPool() ki queue ki
        // koi limit nahi hoti; load badhe to memory khatam ho jaati hai. Yahan saaf mana ho jaata hai.
        ExecutorService executor = new ThreadPoolExecutor(3, 3, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(100));

        TransactionLog log = new TransactionLog();
        PaymentService service = new PaymentService(strategies, log, executor);

        try {
            // Step 4: saari requests turant submit. Yahan koi wait nahi hota.
            List<CompletableFuture<Transaction>> payments = List.of(
                    service.initiatePayment(order("ORD-1", "500"), PaymentMethod.UPI),
                    service.initiatePayment(order("ORD-1", "500"), PaymentMethod.UPI), // Pay do baar dabaya
                    service.initiatePayment(order("ORD-2", "25000"), PaymentMethod.CARD),
                    service.initiatePayment(order("ORD-3", "9000"), PaymentMethod.WALLET), // balance se zyada
                    service.initiatePayment(order("ORD-4", "402"), PaymentMethod.CARD),    // decline
                    service.initiatePayment(order("ORD-5", "408"), PaymentMethod.CARD),    // retry se bachega
                    service.initiatePayment(order("ORD-6", "504"), PaymentMethod.UPI));    // jawab kabhi nahi

            // Step 5: "jab poora ho, tab ye karo". Jo pehle khatam, uska result pehle.
            CompletableFuture<?>[] printed = payments.stream()
                    .map(payment -> payment.thenAccept(Main::printResult))
                    .toArray(CompletableFuture[]::new);

            // Sirf demo ke liye: reconciliation se pehle sabka wait
            CompletableFuture.allOf(printed).join();

            // Step 6: ORD-6 PENDING mein atka hai. Ab gateway se poochho ki hua kya tha.
            new ReconciliationJob(log, gateway, service, Duration.ZERO).run();
            payments.forEach(payment -> payment.thenAccept(t -> {
                if (t.getOrderId().equals("ORD-6")) {
                    printResult(t);
                }
            }));
        } finally {
            // Step 7: graceful shutdown. Naye payments band, jo chal rahe hain unhe poora hone do.
            executor.shutdown();
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        }
    }

    private static void printResult(Transaction t) {
        System.out.printf("RESULT %s -> %s txn=%s%n", t.getOrderId(), t.getStatus(), t.getTransactionId());
    }

    private static Order order(String orderId, String amount) {
        return new Order(orderId, "user-1", new BigDecimal(amount));
    }
}
