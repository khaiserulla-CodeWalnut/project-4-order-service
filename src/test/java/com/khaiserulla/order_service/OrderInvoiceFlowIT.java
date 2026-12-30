package com.khaiserulla.order_service;

import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext
class OrderInvoiceFlowIT {
    @AutoClose
    static final Network network = Network.newNetwork();

    @Container @ServiceConnection
    static final PostgreSQLContainer orders = new PostgreSQLContainer("postgres:17");

    @Container @ServiceConnection
    static final RabbitMQContainer broker = new RabbitMQContainer("rabbitmq:4-management")
            .withNetwork(network).withNetworkAliases("broker");

    @LocalServerPort int port;
    @Autowired JsonMapper json;

    @Test
    void realOrderCreatesAnIssuedInvoiceThroughRabbitMQ() {
        var image = System.getProperty("invoice.image", "invoice-service:order-it");
        try (var db = new PostgreSQLContainer("postgres:17").withNetwork(network).withNetworkAliases("invoice-db");
             var app = new GenericContainer<>(image).withNetwork(network).withExposedPorts(8080)) {
            db.start();
            app.withEnv("SPRING_PROFILES_ACTIVE", "messaging")
                    .withEnv("SPRING_DATASOURCE_URL", "jdbc:postgresql://invoice-db:5432/" + db.getDatabaseName())
                    .withEnv("SPRING_DATASOURCE_USERNAME", db.getUsername())
                    .withEnv("SPRING_DATASOURCE_PASSWORD", db.getPassword())
                    .withEnv("SPRING_RABBITMQ_HOST", "broker")
                    .withEnv("SPRING_RABBITMQ_USERNAME", broker.getAdminUsername())
                    .withEnv("SPRING_RABBITMQ_PASSWORD", broker.getAdminPassword())
                    .waitingFor(Wait.forHttp("/v3/api-docs").forStatusCode(200))
                    .start();

            var invoice = RestClient.create("http://" + app.getHost() + ":" + app.getMappedPort(8080));
            var order = RestClient.create("http://localhost:" + port);
            var customer = invoice.post().uri("/customers").contentType(MediaType.APPLICATION_JSON)
                    .body("{\"name\":\"Mira\",\"email\":\"mira@example.com\"}")
                    .retrieve().toEntity(String.class);
            assertEquals(HttpStatus.CREATED, customer.getStatusCode());
            long customerId = json.readTree(customer.getBody()).get("id").longValue();

            var placed = order.post().uri("/orders").contentType(MediaType.APPLICATION_JSON)
                    .body("""
                            {"customerId":%d,"description":"Mobile","amount":999.99,"taxRate":18}
                            """.formatted(customerId))
                    .retrieve().toEntity(String.class);
            assertEquals(HttpStatus.CREATED, placed.getStatusCode());
            assertEquals("PLACED", json.readTree(placed.getBody()).get("status").asString());

            await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
                var page = json.readTree(invoice.get().uri("/customers/{id}/invoices", customerId)
                        .retrieve().body(String.class));
                assertEquals(1, page.get("totalElements").intValue());
                var saved = page.get("content").get(0);
                assertEquals(customerId, saved.get("customerId").longValue());
                assertEquals("Mobile", saved.get("description").asString());
                assertEquals("ISSUED", saved.get("status").asString());
                assertEquals(new BigDecimal("1179.99"), saved.get("totalAmount").decimalValue());
            });
        }
    }
}
