# Payment Gateway Integration (LLD)

An app needs to take payments by card, UPI and wallet. This project is the low level
design for that, in plain Java, with no database. The gateway itself is simulated.

This is version 3. It adds a gateway layer, safe retries and reconciliation, and marks in the
code what a real deployment would do differently. What is still missing is listed at the end.

- [AWS deployment and migration steps](docs/aws-deployment.md)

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

The gateway in number 3 is simulated, so no real money moves. See [Known gaps](#known-gaps).

## Where this fits in a real system

![System overview](docs/system-overview.png)

The orange box is the payment service. The green parts inside it are in this repo, and the
class diagram below zooms into them. Dashed parts are needed for production and are not
built. Stripe is an example of the external gateway.

Step 8 matters most. The first API response is not always final, as with UPI, where the
user approves later. The gateway sends the final result to our webhook.

## Class diagram

![Class diagram, version 3](docs/class-diagram-v3.png)

Orange borders are the classes added in version 3.

| Version | What changed |
|---|---|
| [1](docs/class-diagram-v1.png) | First design |
| [2](docs/class-diagram-v2.png) | One charge per order with `paymentsByOrder`. `CompletableFuture` instead of `Future` |
| 3 | `PaymentGateway`, retries, reconciliation, one-way status changes |

The `.dot` files in `docs` are the Graphviz sources of the diagrams.

## Entities

| Class | What it does | Why it exists |
|---|---|---|
| `Order` | Holds order id, user id and amount | Says what is being paid for, nothing about how |
| `Transaction` | One payment attempt and its status | One order can have several attempts |
| `PaymentMethod` | `CARD`, `UPI`, `WALLET` | Key used to pick a strategy |
| `PaymentStatus` | `PENDING`, `SUCCESS`, `FAILED` | Life of a transaction |
| `PaymentStrategy` | Interface with `pay(Transaction)` | Lets the service pay without knowing the method |
| `CardPayment`, `UpiPayment`, `WalletPayment` | One `pay()` each | Each method keeps its own rules |
| `PaymentGateway` | Interface with `charge()` and `findStatus()` | Lets us switch from Stripe to Razorpay without touching strategies |
| `ChargeRequest` | What is sent to the gateway, with the idempotency key | Keeps our `Transaction` out of the gateway API |
| `StripeGateway` | Simulated gateway | Shows declines and lost responses |
| `RetryingGateway` | Wraps any gateway and retries timeouts | Retry logic is written once |
| `ReconciliationJob` | Asks the gateway about `PENDING` payments | Settles payments whose response was lost |
| `TransactionLog` | `ConcurrentHashMap` of transaction id to transaction | Stands in for the database |
| `PaymentService` | Picks the strategy, runs it on a thread pool, updates the log | Coordinates everything |

### Relationships

- `PaymentService` **has many** `PaymentStrategy` objects, in a map. They are passed in from outside.
- `PaymentService` **has a** `TransactionLog`. The diagram shows it as owned. The code passes it in through the constructor, which makes testing easier.
- `CardPayment`, `UpiPayment` and `WalletPayment` **implement** `PaymentStrategy`.
- Each strategy **has a** `PaymentGateway`. It never sees `StripeGateway`.
- `RetryingGateway` **implements and wraps** `PaymentGateway`. This is the decorator pattern.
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
    participant G as PaymentGateway

    M->>S: initiatePayment(order, UPI)
    S->>S: strategies.get(UPI)
    S->>S: paymentsByOrder.putIfAbsent(orderId)
    Note over S: Already there? Return that payment and stop
    S->>W: supplyAsync(process, executor)
    S-->>M: CompletableFuture (returned immediately)
    W->>L: save(transaction) as PENDING
    W->>P: pay(transaction)
    P->>G: charge(request, key = transactionId)
    Note over G: On timeout, retry with the same key
    G-->>P: SUCCESS or FAILED
    P-->>W: result
    W->>S: settle(): save status, release the order if FAILED
    W-->>M: thenAccept() runs with the Transaction
```

To read the code, start at `Main`, then `PaymentService.initiatePayment()`, then
`process()`, any one strategy, `RetryingGateway`, and back to `settle()`.

If every retry times out, the payment stays `PENDING`. `ReconciliationJob` later asks the
gateway what happened and calls the same `settle()`.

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
| Timeout | No, stays `PENDING` until reconciled | The user may have been charged before the error |

**Strategy and gateway are separate.** Strategy answers how the user pays. Gateway answers who
moves the money. With both in one class, 3 methods and 2 gateways would need 6 classes.

**Idempotency in two places.**

| Where | Key | Stops |
|---|---|---|
| `paymentsByOrder` | order id | Two payments for one order |
| `ChargeRequest` | transaction id | A retry charging again |

The gateway key is not the order id, because a new attempt after a decline must be treated as new.

**Status moves one way.** `Transaction.complete()` uses compare-and-set, so only the first final
result counts. A late result that disagrees is logged as a conflict and never overwrites.

**Bounded queue.** When the queue is full the request is rejected instead of using up memory.

**Save before paying.** The transaction is stored as `PENDING` before `pay()` is called, so
an attempt is on record even if the payment call breaks.

**BigDecimal for money.** `double` cannot represent values like 0.1 exactly.

## Run it

Needs Java 17+ and Maven.

```bash
mvn test
mvn -q compile && java -cp target/classes com.payment.Main
```

What the demo shows:

| Order | Result | Why |
|---|---|---|
| `ORD-1` | `SUCCESS` | Submitted twice, charged once |
| `ORD-2` | `SUCCESS` | Normal card payment |
| `ORD-3` | `FAILED` | Above the wallet balance, never sent to the gateway |
| `ORD-4` | `FAILED` | Declined by the gateway |
| `ORD-5` | `SUCCESS` | First response lost, retry got the result |
| `ORD-6` | `PENDING`, then `SUCCESS` | Every response lost, settled by reconciliation |

Limits are made up for the demo: card 200000, UPI 100000, wallet 5000.

## Production checklist

Search the code for `PRODUCTION:` to see each point where it applies.

| Concern | In this repo | In production |
|---|---|---|
| Double charge across servers | In-memory map | Unique constraint in the database |
| Storage | In-memory map | PostgreSQL |
| Status change | Compare-and-set | `UPDATE ... WHERE status = 'PENDING'` |
| Lost response | Retry with the same key, with backoff | Same, plus HTTP timeouts and a circuit breaker |
| Unknown outcome | `ReconciliationJob`, run once in the demo | Same job on a schedule, plus webhooks |
| Overload | Bounded queue | Same, plus rate limits at the edge |
| Shutdown | Waits for running payments | Same, on `SIGTERM` |
| Card data | Never handled | Browser sends it to the gateway, we get a token |
| Secrets | None | Secrets manager |

Stripe can remove idempotency keys once they are 24 hours old, and a reused key then counts as
a new request ([Stripe docs](https://docs.stripe.com/api/idempotent_requests)). So retry early,
and use reconciliation after that.

## Known gaps

1. **No real gateway call.** `StripeGateway` is a simulation.
2. **No HTTP API or webhook endpoint.** `settle()` is where a webhook handler would call in, after
   checking the signature.
3. **No database.** By requirement. Everything is lost on restart, and only one server is safe.
4. **A payment the gateway never saw stays `PENDING`.** When to give up on it is a business decision.
5. **A running payment cannot be looked up.** The caller learns the transaction id only when the
   payment completes. The id should be returned up front.
