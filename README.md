# Order Service

Takes orders over REST, saves them in PostgreSQL and publishes an `OrderPlaced` event to RabbitMQ through an outbox table. The Invoice Service listens for that event and creates the invoice. Event formats are in [EVENTS.md](EVENTS.md).

Spring Boot 4.2.1, Java 21, Spring Data JPA, Spring for RabbitMQ, PostgreSQL 17, RabbitMQ 4.

## Run it

Needs Docker running.

```
docker compose up -d
mvn spring-boot:run
```

| What | Where |
|---|---|
| API | http://localhost:8081 |
| Swagger | http://localhost:8081/swagger-ui.html |
| RabbitMQ dashboard | http://localhost:15672 (guest / guest) |
| PostgreSQL | localhost:5435, database `orderdb`, user and password `order` |

Ports are picked so it runs next to the Invoice Service (8080, PostgreSQL 5433).

## API

### POST /orders

```json
{"customerId": 7, "description": "Laptop", "amount": 999.99, "taxRate": 18}
```

201 with the saved order (`status: PLACED`), and an `OrderPlaced` event is published.

| Field | Rule |
|---|---|
| `customerId` | required, positive |
| `description` | required, up to 255 characters |
| `amount` | required, more than 0, at most 2 decimals |
| `taxRate` | required, 0 to 100, at most 2 decimals |

### GET /orders/{id}

200 with the order, 404 if it doesn't exist.

### Errors

Errors use Spring's `ProblemDetail` format. Validation errors list each field:

```json
{"title": "Bad Request", "status": 400, "detail": "Invalid request fields", "fields": {"amount": "must be greater than 0"}}
```

## How events are sent (outbox)

`POST /orders` never talks to RabbitMQ. In one transaction it saves the order and a row in the `outbox` table with the event JSON. `OutboxRelay` runs every second, sends unsent rows to RabbitMQ and sets `published_at` only after RabbitMQ confirms the message and routed it to a queue. If RabbitMQ is down, or no queue is bound yet, orders still return 201 and the events go out once that's fixed.

```
docker compose exec postgres psql -U order -d orderdb -c "select id, published_at from outbox order by created_at;"
```

An empty `published_at` means the event is still waiting.

## See an event in RabbitMQ

Nothing consumes `OrderPlaced` until the Invoice Service listener exists, so to see a message:

1. Place an order. Spring connects to RabbitMQ on the first publish and creates the `orders` exchange. With no queue bound, the event stays pending and the log warns every second.
2. In the dashboard, add a queue `debug.order-placed` and bind it to exchange `orders` with routing key `order.placed`.
3. Within a second the waiting event arrives. The queue shows 1 ready message. Open it with Get messages.

## Tests

`mvn test` with Docker running. `TestcontainersConfiguration` starts PostgreSQL 17 and RabbitMQ in containers and connects the app to them through `@ServiceConnection`, so no properties are needed. Surefire runs tests with `-Duser.timezone=Asia/Kolkata`, because Java on Windows reports `Asia/Calcutta` and PostgreSQL 17 rejects it.

### Round 4 handover tests

Use JDK 21 with Docker running. `mvn test` runs the service, relay and MockMvc tests plus the original context and relay integration tests. The timeout case deliberately leaves a broker confirmation pending for five seconds.

### Cross-service test

`OrderInvoiceFlowIT` uses the real Invoice application. Use a local checkout containing the messaging profile from [Invoice PR #3](https://github.com/khaiserulla-CodeWalnut/project-2--Invoice-Service/pull/3) (verified at `abce1f5`). The following commands assume the Invoice checkout sits beside this repo. Run them from the Order repo and adjust the path if needed.

```sh
docker build -t invoice-service:order-it ../project-2--Invoice-Service
mvn -Dtest=OrderInvoiceFlowIT test
```

For a different local image, pass `-Dinvoice.image=your-image:tag`. To run the complete suite including this test in one command after building the image:

```sh
mvn clean verify -Dtest='*Test,*Tests,OrderInvoiceFlowIT'
```

The test starts Order on a random port. Testcontainers starts two PostgreSQL 17 databases, RabbitMQ 4 and the Invoice image. The test creates a customer through the Invoice API, places a 999.99 order with 18% tax through the Order API and waits up to 20 seconds for the customer’s invoice history. It expects one ISSUED invoice for 1179.99. No running Compose stack or manually published events are required. This check ends at Invoice. Audit and tracing are separate checks.

With no Audit binding in the test network, Invoice may log that its outgoing event is pending. The temporary Invoice outbox is discarded with its database at teardown.
