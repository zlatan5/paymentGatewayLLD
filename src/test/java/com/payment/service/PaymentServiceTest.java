package com.payment.service;

import com.payment.gateway.StripeGateway;
import com.payment.log.TransactionLog;
import com.payment.model.Order;
import com.payment.model.PaymentMethod;
import com.payment.model.PaymentStatus;
import com.payment.model.Transaction;
import com.payment.strategy.CardPayment;
import com.payment.strategy.PaymentStrategy;
import com.payment.strategy.UpiPayment;
import com.payment.strategy.WalletPayment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentServiceTest {

    private final ExecutorService executor = Executors.newFixedThreadPool(10);

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void eachMethodSucceedsWithinItsLimitAndFailsAboveIt() throws Exception {
        PaymentService service = service(Map.of(
                PaymentMethod.CARD, new CardPayment(new StripeGateway()),
                PaymentMethod.UPI, new UpiPayment(new StripeGateway()),
                PaymentMethod.WALLET, new WalletPayment(new StripeGateway())));

        assertEquals(PaymentStatus.SUCCESS, pay(service, "A", PaymentMethod.CARD, "200000"));
        assertEquals(PaymentStatus.FAILED, pay(service, "B", PaymentMethod.CARD, "200001"));
        assertEquals(PaymentStatus.SUCCESS, pay(service, "C", PaymentMethod.UPI, "100000"));
        assertEquals(PaymentStatus.FAILED, pay(service, "D", PaymentMethod.UPI, "100001"));
        assertEquals(PaymentStatus.SUCCESS, pay(service, "E", PaymentMethod.WALLET, "5000"));
        assertEquals(PaymentStatus.FAILED, pay(service, "F", PaymentMethod.WALLET, "5001"));
    }

    @Test
    void initiatePaymentReturnsBeforePaymentFinishes() throws Exception {
        CountDownLatch bankReplies = new CountDownLatch(1);
        PaymentService service = service(Map.of(PaymentMethod.UPI, order -> {
            await(bankReplies);
            return PaymentStatus.SUCCESS;
        }));

        Future<Transaction> future = service.initiatePayment(order("ORD-1", "10"), PaymentMethod.UPI);

        assertFalse(future.isDone());
        bankReplies.countDown();
        assertEquals(PaymentStatus.SUCCESS, future.get(5, TimeUnit.SECONDS).getStatus());
    }

    @Test
    void paymentsRunInParallel() throws Exception {
        // Har payment tab tak rukti hai jab tak 10 ek saath andar na hon.
        // Agar ek-ek karke chalti to latch kabhi 0 nahi hota.
        CountDownLatch allInside = new CountDownLatch(10);
        PaymentService service = service(Map.of(PaymentMethod.CARD, order -> {
            allInside.countDown();
            await(allInside);
            return PaymentStatus.SUCCESS;
        }));

        List<Future<Transaction>> futures = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            futures.add(service.initiatePayment(order("ORD-" + i, "10"), PaymentMethod.CARD));
        }
        for (Future<Transaction> future : futures) {
            assertEquals(PaymentStatus.SUCCESS, future.get(10, TimeUnit.SECONDS).getStatus());
        }
    }

    @Test
    void noTransactionIsLostUnderLoad() throws Exception {
        PaymentService service = service(Map.of(PaymentMethod.UPI, order -> PaymentStatus.SUCCESS));

        List<Future<Transaction>> futures = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            futures.add(service.initiatePayment(order("ORD-" + i, "10"), PaymentMethod.UPI));
        }

        Set<String> ids = new HashSet<>();
        for (Future<Transaction> future : futures) {
            String id = future.get(10, TimeUnit.SECONDS).getTransactionId();
            assertEquals(PaymentStatus.SUCCESS, service.getStatus(id));
            ids.add(id);
        }
        assertEquals(1000, ids.size());
    }

    @Test
    void sameOrderIsChargedOnceEvenWhenRequestsRace() throws Exception {
        AtomicInteger charges = new AtomicInteger();
        PaymentService service = service(Map.of(PaymentMethod.CARD, order -> {
            charges.incrementAndGet();
            return PaymentStatus.SUCCESS;
        }));

        int callers = 50;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService callerPool = Executors.newFixedThreadPool(callers);
        try {
            List<Future<Transaction>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(callerPool.submit(() -> {
                    await(start);
                    return service.initiatePayment(order("ORD-1", "10"), PaymentMethod.CARD)
                            .get(5, TimeUnit.SECONDS);
                }));
            }
            start.countDown();

            Set<String> ids = new HashSet<>();
            for (Future<Transaction> result : results) {
                ids.add(result.get(10, TimeUnit.SECONDS).getTransactionId());
            }
            assertEquals(1, charges.get());
            assertEquals(1, ids.size());
        } finally {
            callerPool.shutdownNow();
        }
    }

    @Test
    void failedOrderCanBeRetriedWithAnotherMethod() throws Exception {
        PaymentService service = service(Map.of(
                PaymentMethod.WALLET, order -> PaymentStatus.FAILED,
                PaymentMethod.CARD, order -> PaymentStatus.SUCCESS));

        assertEquals(PaymentStatus.FAILED, pay(service, PaymentMethod.WALLET, "10"));
        assertEquals(PaymentStatus.SUCCESS, pay(service, PaymentMethod.CARD, "10"));
    }

    @Test
    void unknownOutcomeStaysPendingAndIsNotChargedAgain() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        PaymentService service = service(Map.of(PaymentMethod.CARD, order -> {
            calls.incrementAndGet();
            throw new IllegalStateException("gateway timeout");
        }));

        assertEquals(PaymentStatus.PENDING, pay(service, PaymentMethod.CARD, "10"));
        assertEquals(PaymentStatus.PENDING, pay(service, PaymentMethod.CARD, "10"));
        assertEquals(1, calls.get());
    }

    @Test
    void oneCallerCancellingDoesNotAffectAnother() throws Exception {
        CountDownLatch bankReplies = new CountDownLatch(1);
        PaymentService service = service(Map.of(PaymentMethod.UPI, order -> {
            await(bankReplies);
            return PaymentStatus.SUCCESS;
        }));

        service.initiatePayment(order("ORD-1", "10"), PaymentMethod.UPI).cancel(true);
        Future<Transaction> second = service.initiatePayment(order("ORD-1", "10"), PaymentMethod.UPI);
        bankReplies.countDown();

        assertEquals(PaymentStatus.SUCCESS, second.get(5, TimeUnit.SECONDS).getStatus());
    }

    @Test
    void rejectsUnsupportedMethodUnknownIdAndBadAmount() {
        PaymentService service = service(Map.of(PaymentMethod.CARD, new CardPayment(new StripeGateway())));

        assertThrows(IllegalArgumentException.class,
                () -> service.initiatePayment(order("ORD-1", "10"), PaymentMethod.UPI));
        assertThrows(IllegalArgumentException.class, () -> service.getStatus("nope"));
        assertThrows(IllegalArgumentException.class, () -> order("ORD-1", "0"));
    }

    private PaymentService service(Map<PaymentMethod, PaymentStrategy> strategies) {
        return new PaymentService(strategies, new TransactionLog(), executor);
    }

    private static PaymentStatus pay(PaymentService service, PaymentMethod method, String amount) throws Exception {
        return pay(service, "ORD-1", method, amount);
    }

    private static PaymentStatus pay(PaymentService service, String orderId, PaymentMethod method, String amount)
            throws Exception {
        return service.initiatePayment(order(orderId, amount), method).get(5, TimeUnit.SECONDS).getStatus();
    }

    private static Order order(String id, String amount) {
        return new Order(id, "user-1", new BigDecimal(amount));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
