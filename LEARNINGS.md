# Learnings - Project 4

## 29 December - Khaiser, Order Service

- Services talking through events: the Order Service doesn't call the Invoice Service. It publishes `OrderPlaced` and returns 201 straight away. The invoice is created later, even if the Invoice Service was down when the order came in.
- Exchange, queue, binding, routing key: the publisher sends to an exchange with a routing key, a binding says which queue gets that key, and the queue stores the message until a consumer takes it. The exchange stores nothing.
- Who creates what: the publisher declares the exchange, the consumer declares its queue and binding.
- Spring for RabbitMQ (classic queues) vs RabbitMQ Streams: queues remove a message once it's processed and support retries and dead-letter queues. Streams keep a replayable log, like Kafka.
- `RabbitTemplate.convertAndSend(exchange, routingKey, object)` converts the record to JSON with the `MessageConverter` bean and sends it. Spring Boot plugs the converter into the template on its own.
- Spring connects to RabbitMQ lazily, so declared exchanges only appear after the first message.
- `delivery_mode: 2` means persistent. Spring also adds a `__TypeId__` header with the Java class name.
- `@Bean` in practice: `TopicExchange` and the JSON converter are library classes, so they come from methods in a `@Configuration` class.
- start.spring.io turns `order-service` into the package `order_service`, because Java names can't contain `-`. The `package` line must match the folder.
- `order` is an SQL keyword, so the table is `orders`.
- Each service owns its data. The order keeps only `customerId`, not a relation to a customer table.
- `@RestControllerAdvice` + `@ExceptionHandler`: the controller has no try/catch. Exceptions go up the call stack to Spring MVC's `DispatcherServlet`, which hands them to the matching handler.
- `ProblemDetail` is Spring's standard error body (RFC 7807).
- Validation with `@Digits(integer, fraction)` matches the column precision, so the database never gets more decimals than it stores.
- Saving and then publishing are two separate steps. If the publish fails, the order is saved without an event.
- The outbox pattern fixes that: save the order and the event in one database transaction, and let a separate job send the event to RabbitMQ. The outbox table only stores rows; `OutboxRelay` is the code that reads and sends them.
- With RabbitMQ stopped, `POST /orders` still returned 201, the relay logged a retry every second, and the event went out by itself once RabbitMQ was back.
- At-least-once delivery: if the app crashes between sending and marking a row published, the event is sent again. That's why every event has an `eventId`.
- `@Scheduled(fixedDelay = 1000)` runs a method every second after the previous run ends. It needs `@EnableScheduling`.
- `convertAndSend` turns an object into JSON. `send` takes a ready `Message`, which fits because the outbox already stores JSON. That also drops the `__TypeId__` header.
- Saving each row right after it's sent means one failure doesn't undo the rows already sent.
- JSON → DTO is done by Spring before the controller runs, DTO → entity by the service, and back the same way. DTOs stay between the client, controller and service; entities between the service and repository.
- `send` not throwing only means the message left the app. With no queue bound, RabbitMQ drops it silently, and my first relay marked it published. Asif reproduced it.
- Publisher confirms (`publisher-confirm-type=correlated`): RabbitMQ answers each publish with ACK or NACK, matched to a `CorrelationData`.
- Mandatory + returns (`template.mandatory=true`, `publisher-returns=true`): an unroutable message comes back instead of being dropped. It still gets an ACK, so ACK alone isn't proof. Mark published only on ACK with no return.
- `correlation.getFuture().get(5, SECONDS)` waits for the confirm. Spring sets the return before the confirm completes.
- `AmqpAdmin` declares queues and bindings from code, and `rabbit.receive(queue, timeout)` reads a message, which is handy in tests.
- RabbitMQ 4 refuses non-durable, non-exclusive queues.
- A background job in a test needs polling: check every 100 ms up to a limit, instead of guessing the timing.

## 30 December 2026 — Asif, taking over Order

- I started with Khaiser’s controller and publisher. A 201 tells me the API accepted an order. I still need to verify that a consumer received the event. I covered valid and invalid input and tested the relay separately.
- I reproduced a missing binding. RabbitMQ can acknowledge an unroutable publish. Khaiser updated the relay to check mandatory returns as well as publisher confirms. My tests cover the case where the relay must leave a row pending for retry.
- In `OrderInvoiceFlowIT` I create a customer, place a 999.99 order with 18% tax and poll Invoice for up to 20 seconds. Checking for one ISSUED invoice totalling 1179.99 catches both duplicate creation and a missing delivery. Polling lets the test finish as soon as the invoice appears.
- That test ends at Invoice. For the presentation rehearsal I also queried Audit by order ID and compared the invoice ID, customer, total and status.

## 31 December - Khaiser, tracing

- The outbox delay breaks a trace: the relay runs on a scheduler thread with no request context. Saving `traceparent` with the row and resuming it around the send joins the publish back to the original trace.
- `W3CTraceContextPropagator` turns the current trace into a `traceparent` string and back. The OpenTelemetry API is a thin layer; the agent provides the implementation at runtime.
- A `Scope` from `makeCurrent()` must be closed, so try-with-resources keeps the resumed trace from leaking into the next row.
