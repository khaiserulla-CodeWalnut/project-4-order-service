# Handover - Project 4: Order Service (Khaiser, Round 3)

## What's done

- `Order` entity in table `orders` (`order` is an SQL keyword). Only `customerId` is stored, no customer table: customers belong to the Invoice Service.
- `POST /orders` and `GET /orders/{id}` with validation and `ApiErrors` for readable 400 and 404 responses.
- `OrderPlaced` goes out through an outbox. `OrderService.placeOrder` saves the order and an `outbox` row with the event JSON in one transaction. `OutboxRelay` (`@Scheduled`, every second) sends unsent rows to exchange `orders` with routing key `order.placed`. A row is marked published only when RabbitMQ confirms the message (publisher confirms, correlated) and it wasn't returned as unroutable (mandatory + returns). On a return, NACK, timeout or send failure it stays pending and is retried. `RabbitConfig` declares the exchange.
- Event formats for both directions are in [EVENTS.md](EVENTS.md). I wrote `InvoiceGenerated` too, so you can build against it.
- Checked by hand: orders saved, 400 and 404 bodies, the event arriving in a bound queue with the expected JSON and headers, with RabbitMQ stopped: the order still returned 201, the relay kept retrying, and the event was delivered once RabbitMQ was started again. With no queue bound: every send came back ACK + returned, the row stayed pending, and the original event arrived as soon as a queue was bound.
- `OutboxRelayIntegrationTest` (Testcontainers PostgreSQL + RabbitMQ) covers the no-queue case: places one order, checks `publishedAt` stays null, binds a queue, and checks the same event (same `eventId` and `message_id`) arrives before the row is marked published.

## What you add in Round 4

In the Invoice Service:
- Declare `invoice-service.order-placed`, bind it to `orders` / `order.placed`, and add a `@RabbitListener` that creates the invoice with the existing `InvoiceService.createInvoice`.
- Skip events whose `eventId` was already processed.
- Retry a few times, then send to `invoice-service.order-placed.dlq`. An unknown `customerId` should go straight to the DLQ.
- Publish `InvoiceGenerated` to exchange `invoices` with routing key `invoice.generated`.
- Redis cache if there's time.

## What to test on my code

- Unit test for `OrderService`: the order is saved and an outbox row is saved with exchange `orders`, key `order.placed` and a payload holding the saved order's ID. Mock the two repositories.
- Unit test for `OutboxRelay`: a row is marked published only on ACK with no return. It stays pending on a return, a NACK, a timeout or when `send` throws, and later rows aren't sent in that run.
- Controller tests: 201 with the body, 400 for each invalid field, 404 for an unknown order, 400 for `/orders/abc`.
- One integration test: place an order with a real RabbitMQ from Testcontainers and check the invoice gets created. `TestcontainersConfiguration` already starts PostgreSQL and RabbitMQ, and `OutboxRelayIntegrationTest` shows how to bind a queue and read a message from a test.

## Things that tripped me up

- start.spring.io set Java 17 and the package `com.khaiserulla.order_service` (the `-` in `order-service` becomes `_`). Fixed the Java version. Every class must be under that package or component scanning won't find it.
- The `orders` exchange doesn't appear in the dashboard until the first message is sent, because Spring connects to RabbitMQ lazily.
- A message sent while no queue is bound is dropped, and `send` doesn't throw. My first relay marked those rows published and lost the event. Asif caught it.
- RabbitMQ 4 refuses non-durable, non-exclusive queues (`transient_nonexcl_queues` is deprecated). Test queues need to be durable or exclusive.

## Known gaps

- Delivery is at least once. If the app stops after sending an event but before marking it published, it's sent again. The consumer has to skip repeats by `eventId`.
- One relay instance is assumed. Two copies of the service would both pick up the same rows. With more instances the query would need `FOR UPDATE SKIP LOCKED`.
- Published outbox rows are never cleaned up.
- `customerId` isn't checked. The Order Service can't see the Invoice Service's customers.
- Orders stay `PLACED`. Nothing listens for `InvoiceGenerated` yet, so `INVOICED` is never set.
- An event stays pending until some queue is bound, and the relay logs a warning every second while it waits. Events behind it wait too, so they go out in order.

## Round 4 test exchange — Asif

I started from merged Order commit `dc4edf8`. I added tests and documentation only. Khaiser’s original context and missing-binding checks are unchanged.

| Class | Cases | Behavior checked |
| --- | ---: | --- |
| OrderServiceTest | 5 | Saving the requested fields, generated ID in the v1 event, exchange, key, payload, failure propagation and lookup |
| OutboxRelayTest | 7 | Persistent JSON, ACK, return despite ACK, NACK, timeout, broker exception, stopping a failed batch, retry identity and empty outbox |
| OrderControllerTest | 19 | Creation, field validation, unreadable JSON, lookup, 404 and invalid ID |
| OrderInvoiceFlowIT | 1 | HTTP order creation through the real relay and RabbitMQ to a customer invoice in a separate service |

See the [cross-service instructions](README.md#cross-service-test) for the Invoice image and explicit Maven command. The Invoice draft widens total_amount to NUMERIC(13,2) for maximum legal amounts with tax. Its own integration suite covers that boundary. The cross-service example here uses 999.99 at 18%.

## Tracing - Khaiser, 31 December

Branch `feature/tracing`.

- The Order outbox saves the current W3C `traceparent` with each row, and the relay resumes it around `rabbit.send`. The publish then belongs to the original trace instead of starting a new one on the scheduler thread. `OutboxTrace` holds the two helpers, and `opentelemetry-api` comes from Spring Boot's dependency management.
- Without the agent there is no trace: `traceparent` stays null and the relay behaves exactly as before.
- Every log line shows `[service,traceId,spanId]` through `logging.pattern.level`.
- `OutboxTraceTest` covers saving and resuming the trace, the saved trace on a placed order, and the relay sending inside it.
- How to run all three services with the agent and Jaeger: see the Audit Service README, "Trace one order across all three services".
