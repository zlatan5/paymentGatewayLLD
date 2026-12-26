# Payment Gateway Integration (LLD)

An app needs to take payments by card, UPI and wallet. This project is the low level
design for that, in plain Java, with no database. The gateway itself is simulated.

This is version 1. It matches the class diagram below, gaps included. The gaps are
listed at the end and are the next thing to work on.

## Requirements

**Functional**

1. A user can start a payment for an order.
2. Card, UPI and wallet are supported.
3. The gateway verifies the payment and confirms success or failure.
4. Every payment attempt is recorded.
5. The user gets the final status.

**Non-functional**

1. Modular, and easy to extend with new gateways.
2. Payments run concurrently.
3. No external database.
4. Logs are clear enough for a demo and for debugging.

Version 1 only simulates number 3, and does not yet cover new gateways. See [Known gaps](#known-gaps).

## Class diagram

![Class diagram, version 1](docs/class-diagram-v1.png)

## Entities

| Class | What it does | Why it exists |
|---|---|---|
| `Order` | Holds order id, user id and amount | Says what is being paid for, nothing about how |
| `Transaction` | One payment attempt and its status | One order can have several attempts |
| `PaymentMethod` | `CARD`, `UPI`, `WALLET` | Key used to pick a strategy |
| `PaymentStatus` | `PENDING`, `SUCCESS`, `FAILED` | Life of a transaction |
| `PaymentStrategy` | Interface with `pay(Order)` | Lets the service pay without knowing the method |
| `CardPayment`, `UpiPayment`, `WalletPayment` | One `pay()` each | Each method keeps its own rules |
| `TransactionLog` | `ConcurrentHashMap` of transaction id to transaction | Stands in for the database |
| `PaymentService` | Picks the strategy, runs it on a thread pool, updates the log | Coordinates everything |

### Relationships

- `PaymentService` **has many** `PaymentStrategy` objects, in a map. They are passed in from outside.
- `PaymentService` **has a** `TransactionLog`. The diagram shows it as owned. The code passes it in through the constructor, which makes testing easier.
- `CardPayment`, `UpiPayment` and `WalletPayment` **implement** `PaymentStrategy`.
- `TransactionLog` **stores many** `Transaction` objects.
- `PaymentService` **uses** `Order` as a method argument and does not keep it.

## How a payment flows

```mermaid
sequenceDiagram
    participant M as Main
    participant S as PaymentService
    participant W as Worker thread
    participant L as TransactionLog
    participant P as PaymentStrategy

    M->>S: initiatePayment(order, UPI)
    S->>S: strategies.get(UPI)
    S->>W: executor.submit(process)
    S-->>M: Future (returned immediately)
    W->>L: save(transaction) as PENDING
    W->>P: pay(order)
    P-->>W: SUCCESS or FAILED
    W->>W: transaction.updateStatus(result)
    M->>S: future.get() waits for the result
    W-->>M: Transaction
```

To read the code, start at `Main`, then `PaymentService.initiatePayment()`, then
`process()`, then any one strategy.

## Design choices

**Strategy pattern.** To add net banking, write a `NetBankingPayment` class, add an enum
value, and register it in the map. `PaymentService` stays closed for modification.

**ConcurrentHashMap.** Several worker threads save at the same time. A plain `HashMap` can lose entries.

**ExecutorService and Future.** The caller gets a `Future` straight away and the payment
runs on a pool thread. The pool size limits how many run at once.

**Save before paying.** The transaction is stored as `PENDING` before `pay()` is called, so
an attempt is on record even if the payment call breaks.

**BigDecimal for money.** `double` cannot represent values like 0.1 exactly.

## Run it

Needs Java 17+ and Maven.

```bash
mvn test
mvn -q compile && java -cp target/classes com.payment.Main
```

In the demo, `ORD-4` is meant to fail, because it is above the wallet balance.

Limits are made up for the demo: card 200000, UPI 100000, wallet 5000.

## Known gaps

1. **Double charge.** Two requests for the same order create two transactions and both get
   charged. The log is keyed by transaction id, so it cannot catch this. Needs a second map
   keyed by order id, using `putIfAbsent`.
2. **No gateway abstraction.** Strategies are per payment method. Moving from Stripe to Razorpay
   would mean editing every strategy. Needs a `PaymentGateway` interface, which is also
   where payment verification belongs.
3. **`Future.get()` blocks.** `CompletableFuture` would allow chaining the next step.
4. **A pending payment cannot be looked up.** The caller only learns the transaction id once the
   future completes, so `getStatus()` never returns `PENDING` to them in practice. The id
   should be returned up front.
5. **An exception is treated as `FAILED`.** With a real gateway, a timeout may still have charged the
   user, so the status has to be verified first.
