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
