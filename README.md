# Payment Gateway Integration (LLD)

An app needs to take payments by card, UPI and wallet. This project is the low level
design for that, in plain Java, with no database. The gateway itself is simulated.

This is version 2. Version 1 could charge an order twice and made the caller wait for
each result. Both are fixed here. What is still missing is listed at the end.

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

The gateway in number 3 is only simulated, and new gateways are not covered yet. See [Known gaps](#known-gaps).

## Where this fits in a real system

![System overview](docs/system-overview.png)

The orange box is the payment service. The green parts inside it are in this repo, and the
class diagram below zooms into them. Dashed parts are needed for production and are not
built. Stripe is an example of the external gateway.

Step 8 matters most. The first API response is not always final, as with UPI, where the
user approves later. The gateway sends the final result to our webhook.

## Class diagram

![Class diagram, version 2](docs/class-diagram-v2.png)

Changes from [version 1](docs/class-diagram-v1.png), both in `PaymentService`:

| | Version 1 | Version 2 |
|---|---|---|
| Same order paid twice | Two charges | One charge, using `paymentsByOrder` |
| Return type | `Future` | `CompletableFuture` |

The `.dot` files in `docs` are the Graphviz sources of the diagrams.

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
    S->>S: paymentsByOrder.putIfAbsent(orderId)
    Note over S: Already there? Return that payment and stop
    S->>W: supplyAsync(process, executor)
    S-->>M: CompletableFuture (returned immediately)
    W->>L: save(transaction) as PENDING
    W->>P: pay(order)
    P-->>W: SUCCESS or FAILED
    W->>W: transaction.updateStatus(result)
    W->>S: finish(): release the order if FAILED
    W-->>M: thenAccept() runs with the Transaction
```

To read the code, start at `Main`, then `PaymentService.initiatePayment()`, then
`process()`, any one strategy, and `finish()`.

## Design choices

**Strategy pattern.** To add net banking, write a `NetBankingPayment` class, add an enum
value, and register it in the map. `PaymentService` stays closed for modification.

**ConcurrentHashMap.** Several worker threads save at the same time. A plain `HashMap` can lose entries.

**ExecutorService.** Payments run on pool threads. The pool size limits how many run at once.

**CompletableFuture, not Future.** With `Future` the only way to get the result is to block on
`get()`. `CompletableFuture` lets the caller say what to do next with `thenAccept()`.

**One payment per order.** `putIfAbsent` is atomic, so when two requests race, only one starts a
payment and the other gets the same result. What happens next depends on the outcome:

| Outcome | Order can be paid again? | Why |
|---|---|---|
| `SUCCESS` | No | Already paid |
| `FAILED` | Yes | Clearly declined, no money moved |
| Exception | No, stays `PENDING` | The user may have been charged before the error |

**Save before paying.** The transaction is stored as `PENDING` before `pay()` is called, so
an attempt is on record even if the payment call breaks.

**BigDecimal for money.** `double` cannot represent values like 0.1 exactly.

## Run it

Needs Java 17+ and Maven.

```bash
mvn test
mvn -q compile && java -cp target/classes com.payment.Main
```

In the demo, `ORD-1` is submitted twice and charged once. `ORD-4` is meant to fail, because it is above the wallet balance.

Limits are made up for the demo: card 200000, UPI 100000, wallet 5000.

## Known gaps

1. **No gateway abstraction.** Strategies are per payment method. Moving from Stripe to Razorpay
   would mean editing every strategy. Needs a `PaymentGateway` interface.
2. **No verification.** A payment whose outcome is unknown stays `PENDING` for good. The gateway has
   to be asked, or its webhook handled, to settle it.
3. **A running payment cannot be looked up.** The caller learns the transaction id only when the
   payment completes. The id should be returned up front.
4. **Works on one server only.** `paymentsByOrder` is in memory, so it is lost on restart and not
   shared between servers, and it never shrinks. Production needs a unique constraint in the
   database, plus the gateway's own idempotency key.
