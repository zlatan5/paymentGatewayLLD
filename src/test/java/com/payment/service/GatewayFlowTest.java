package com.payment.service;

import com.payment.gateway.ChargeRequest;
import com.payment.gateway.GatewayTimeoutException;
import com.payment.gateway.PaymentGateway;
import com.payment.gateway.RetryingGateway;
import com.payment.log.TransactionLog;
import com.payment.model.Order;
import com.payment.model.PaymentMethod;
import com.payment.model.PaymentStatus;
import com.payment.model.Transaction;
import com.payment.strategy.CardPayment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GatewayFlowTest {

    /** Pehli timeouts calls ka jawab kho deta hai, uske baad answer lautata hai. */
    private static class FakeGateway implements PaymentGateway {
        final List<String> keys = new ArrayList<>();
        int timeouts;
        PaymentStatus answer = PaymentStatus.SUCCESS;
        Optional<PaymentStatus> recorded = Optional.empty();

        @Override
        public synchronized PaymentStatus charge(ChargeRequest request) {
            keys.add(request.idempotencyKey());
            if (keys.size() <= timeouts) {
                throw new GatewayTimeoutException("test");
            }
            return answer;
        }

        @Override
        public Optional<PaymentStatus> findStatus(String idempotencyKey) {
            return recorded;
        }
    }

    private final FakeGateway fake = new FakeGateway();
    private final TransactionLog log = new TransactionLog();
    private ExecutorService executor = Executors.newFixedThreadPool(2);
    private PaymentService service = serviceWith(executor);

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void retriesTimeoutWithTheSameKey() throws Exception {
        fake.timeouts = 2;

        assertEquals(PaymentStatus.SUCCESS, pay().getStatus());
        assertEquals(3, fake.keys.size());
        assertEquals(1, new HashSet<>(fake.keys).size());
    }

    @Test
    void doesNotRetryADecline() throws Exception {
        fake.answer = PaymentStatus.FAILED;

        assertEquals(PaymentStatus.FAILED, pay().getStatus());
        assertEquals(1, fake.keys.size());
    }

    @Test
    void newAttemptAfterDeclineUsesANewKey() throws Exception {
        fake.answer = PaymentStatus.FAILED;
        pay();
        fake.answer = PaymentStatus.SUCCESS;
        assertEquals(PaymentStatus.SUCCESS, pay().getStatus());

        assertNotEquals(fake.keys.get(0), fake.keys.get(1));
    }

    @Test
    void reconciliationSettlesUnknownPaymentWithoutChargingAgain() throws Exception {
        fake.timeouts = 3;
        Transaction transaction = pay();
        assertEquals(PaymentStatus.PENDING, transaction.getStatus());

        fake.recorded = Optional.of(PaymentStatus.SUCCESS);
        reconcile(Duration.ZERO);

        assertEquals(PaymentStatus.SUCCESS, transaction.getStatus());
        assertEquals(3, fake.keys.size());
    }

    @Test
    void orderCanBePaidAgainAfterReconciliationFindsAFailure() throws Exception {
        fake.timeouts = 3;
        Transaction first = pay();
        fake.recorded = Optional.of(PaymentStatus.FAILED);
        reconcile(Duration.ZERO);

        Transaction second = pay();
        assertEquals(PaymentStatus.FAILED, first.getStatus());
        assertEquals(PaymentStatus.SUCCESS, second.getStatus());
    }

    @Test
    void reconciliationLeavesUnseenAndRecentPaymentsAlone() throws Exception {
        fake.timeouts = 3;
        Transaction transaction = pay();

        reconcile(Duration.ZERO); // gateway ko kuch pata nahi
        assertEquals(PaymentStatus.PENDING, transaction.getStatus());

        fake.recorded = Optional.of(PaymentStatus.SUCCESS);
        reconcile(Duration.ofHours(1)); // abhi bahut naya hai
        assertEquals(PaymentStatus.PENDING, transaction.getStatus());
    }

    @Test
    void finalStatusNeverChanges() throws Exception {
        Transaction transaction = pay();
        service.settle(transaction.getTransactionId(), PaymentStatus.FAILED);

        assertEquals(PaymentStatus.SUCCESS, transaction.getStatus());
        assertEquals(transaction.getTransactionId(), pay().getTransactionId()); // order ab bhi locked
    }

    @Test
    void fullQueueRejectsButOrderCanBeRetried() throws Exception {
        executor.shutdownNow();
        executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1));
        service = serviceWith(executor);
        CountDownLatch release = new CountDownLatch(1);
        executor.submit(() -> release.await(5, TimeUnit.SECONDS)); // thread busy
        executor.submit(() -> { });                               // queue full

        assertThrows(RejectedExecutionException.class, this::pay);

        release.countDown();
        while (((ThreadPoolExecutor) executor).getCompletedTaskCount() < 2) {
            Thread.sleep(5);
        }
        assertEquals(PaymentStatus.SUCCESS, pay().getStatus());
    }

    private PaymentService serviceWith(ExecutorService pool) {
        PaymentGateway gateway = new RetryingGateway(fake, 3, 1);
        return new PaymentService(Map.of(PaymentMethod.CARD, new CardPayment(gateway)), log, pool);
    }

    private void reconcile(Duration minimumAge) {
        new ReconciliationJob(log, fake, service, minimumAge).run();
    }

    private Transaction pay() throws Exception {
        Order order = new Order("ORD-1", "user-1", new BigDecimal("10"));
        return service.initiatePayment(order, PaymentMethod.CARD).get(5, TimeUnit.SECONDS);
    }
}
