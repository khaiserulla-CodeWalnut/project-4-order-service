# Events

The Order Service and the Invoice Service never call each other. They only share RabbitMQ and the two events below. This file is the contract: if a field changes, bump `version` and update this file.

All events are JSON, sent with `content_type: application/json`, `delivery_mode: 2` (persistent) and `message_id` set to the `eventId`. Times are UTC.

The Order Service sends events through an outbox: the event is saved in the same database transaction as the order and published by a background job. An event is marked sent only after RabbitMQ confirms it and routed it to at least one queue, so an event published before your queue exists waits and is delivered once the queue is bound. Delivery is at least once, so a consumer can occasionally get the same event twice and must skip repeats by `eventId`.

## Fields every event has

| Field | Type | Why |
|---|---|---|
| `eventId` | UUID | RabbitMQ can deliver a message more than once. The consumer stores processed IDs and skips repeats, so one order never creates two invoices. |
| `eventType` | string | `OrderPlaced` or `InvoiceGenerated` |
| `version` | int | Starts at 1. Lets a consumer tell old and new formats apart. |
| `occurredAt` | ISO-8601 UTC | When it happened, e.g. `2026-12-29T08:30:56.035Z` |

## OrderPlaced

Published by the Order Service after an order is saved.

| | |
|---|---|
| Exchange | `orders` (topic, durable) |
| Routing key | `order.placed` |
| Queue | `invoice-service.order-placed`, declared by the Invoice Service |
| Dead-letter queue | `invoice-service.order-placed.dlq`, declared by the Invoice Service |

```json
{
  "eventId": "c5db3bff-8a56-4848-a90b-ec1f0a5fe99d",
  "eventType": "OrderPlaced",
  "version": 1,
  "occurredAt": "2026-12-29T08:30:56.035864300Z",
  "orderId": 3,
  "customerId": 2,
  "description": "Mobile",
  "amount": 999.99,
  "taxRate": 18
}
```

`customerId`, `description`, `amount` and `taxRate` are the same fields `POST /invoices` takes, already validated by the Order Service (amount > 0 with 2 decimals, tax rate 0 to 100 with 2 decimals).

## InvoiceGenerated

Published by the Invoice Service after it creates the invoice for an order.

| | |
|---|---|
| Exchange | `invoices` (topic, durable) |
| Routing key | `invoice.generated` |
| Queue | `order-service.invoice-generated`, declared by the Order Service when it starts listening |

```json
{
  "eventId": "0a9b8c7d-6e5f-4a3b-2c1d-0e9f8a7b6c5d",
  "eventType": "InvoiceGenerated",
  "version": 1,
  "occurredAt": "2026-12-29T08:30:58Z",
  "orderId": 3,
  "invoiceId": 15,
  "customerId": 2,
  "totalAmount": 1179.99,
  "status": "ISSUED"
}
```

`orderId` lets the Order Service match the invoice back to its order.

## Things to know as a consumer

- **Declare your queue and binding at startup.** An exchange stores nothing. The Order Service keeps an event pending until a queue is bound, so nothing is lost, but nothing arrives either until you bind.
- **Unknown customer.** Customers only exist in the Invoice Service. The Order Service passes `customerId` through without checking it. An `OrderPlaced` with a customer the Invoice Service doesn't know should go to the dead-letter queue, not be retried forever.
- **No `__TypeId__` header.** The payload is sent as ready-made JSON, so there's no Java class name in the headers. Map it to your own record by the listener's parameter type, with a JSON message converter on the consumer side.
