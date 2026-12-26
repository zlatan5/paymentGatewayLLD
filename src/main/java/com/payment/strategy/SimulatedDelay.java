package com.payment.strategy;

/** Network call ka time simulate karta hai, taaki demo mein concurrency dikhe. */
final class SimulatedDelay {

    private SimulatedDelay() {
    }

    static void of(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            // interrupt flag wapas set karo, warna thread pool ko pata nahi chalega
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Payment interrupted", e);
        }
    }
}
