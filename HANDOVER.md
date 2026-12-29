# Handover - Project 4: Order Service (Khaiser, Round 3)

## What's done

- `Order` entity in table `orders` (`order` is an SQL keyword). Only `customerId` is stored, no customer table: customers belong to the Invoice Service.
- `POST /orders` and `GET /orders/{id}` with validation and `ApiErrors` for readable 400 and 404 responses.
- `OrderPlaced` goes out through an outbox. `OrderService.placeOrder` saves the order and an `outbox` row with the event JSON in one transaction. `OutboxRelay` (`@Scheduled`, every second) sends unsent rows to exchange `orders` with routing key `order.placed` and marks them published. `RabbitConfig` declares the exchange.
- Event formats for both directions are in [EVENTS.md](EVENTS.md). I wrote `InvoiceGenerated` too, so you can build against it.
- Checked by hand: orders saved, 400 and 404 bodies, the event arriving in a bound queue with the expected JSON and headers, and with RabbitMQ stopped: the order still returned 201, the relay kept retrying, and the event was delivered once RabbitMQ was started again.

## What you add in Round 4

In the Invoice Service:
- Declare `invoice-service.order-placed`, bind it to `orders` / `order.placed`, and add a `@RabbitListener` that creates the invoice with the existing `InvoiceService.createInvoice`.
- Skip events whose `eventId` was already processed.
- Retry a few times, then send to `invoice-service.order-placed.dlq`. An unknown `customerId` should go straight to the DLQ.
- Publish `InvoiceGenerated` to exchange `invoices` with routing key `invoice.generated`.
- Redis cache if there's time.

## What to test on my code

- Unit test for `OrderService`: the order is saved and an outbox row is saved with exchange `orders`, key `order.placed` and a payload holding the saved order's ID. Mock the two repositories.
- Unit test for `OutboxRelay`: unsent rows are sent with the right exchange, key, JSON body and `message_id`, then marked published. When `RabbitTemplate.send` throws, the row stays unsent and later rows aren't sent in that run.
- Controller tests: 201 with the body, 400 for each invalid field, 404 for an unknown order, 400 for `/orders/abc`.
- One integration test: place an order with a real RabbitMQ from Testcontainers and check the invoice gets created. `TestcontainersConfiguration` already starts PostgreSQL and RabbitMQ.

## Things that tripped me up

- start.spring.io set Java 17 and the package `com.khaiserulla.order_service` (the `-` in `order-service` becomes `_`). Fixed the Java version. Every class must be under that package or component scanning won't find it.
- The `orders` exchange doesn't appear in the dashboard until the first message is sent, because Spring connects to RabbitMQ lazily.
- A message sent while no queue is bound is dropped.

## Known gaps

- Delivery is at least once. If the app stops after sending an event but before marking it published, it's sent again. The consumer has to skip repeats by `eventId`.
- One relay instance is assumed. Two copies of the service would both pick up the same rows. With more instances the query would need `FOR UPDATE SKIP LOCKED`.
- Published outbox rows are never cleaned up.
- `customerId` isn't checked. The Order Service can't see the Invoice Service's customers.
- Orders stay `PLACED`. Nothing listens for `InvoiceGenerated` yet, so `INVOICED` is never set.
- Only the generated `contextLoads` test exists. Tests are your part of Round 4.
