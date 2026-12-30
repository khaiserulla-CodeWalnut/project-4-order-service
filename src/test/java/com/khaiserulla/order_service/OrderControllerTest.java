package com.khaiserulla.order_service;

import com.khaiserulla.order_service.controller.OrderController;
import com.khaiserulla.order_service.dto.CreateOrderRequest;
import com.khaiserulla.order_service.dto.OrderResponse;
import com.khaiserulla.order_service.model.OrderStatus;
import com.khaiserulla.order_service.service.OrderService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(OrderController.class)
class OrderControllerTest {
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @MockitoBean OrderService orders;

    private static final CreateOrderRequest REQUEST = new CreateOrderRequest(
            2L, "Mobile", new BigDecimal("999.99"), new BigDecimal("18"));
    private static final OrderResponse RESPONSE = new OrderResponse(
            42L, 2L, "Mobile", REQUEST.amount(), REQUEST.taxRate(), OrderStatus.PLACED,
            Instant.parse("2026-12-29T08:30:56Z"));

    @Test
    void createsOrderWithSubmittedFieldsAndGeneratedId() throws Exception {
        when(orders.placeOrder(REQUEST)).thenReturn(RESPONSE);
        mvc.perform(post("/orders").contentType("application/json").content(json.writeValueAsBytes(REQUEST)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.customerId").value(2))
                .andExpect(jsonPath("$.description").value("Mobile"))
                .andExpect(jsonPath("$.amount").value(999.99))
                .andExpect(jsonPath("$.taxRate").value(18))
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-29T08:30:56Z"));
        verify(orders).placeOrder(REQUEST);
    }

    static Stream<Arguments> invalidFields() {
        return Stream.of(
                arguments("customerId", null), arguments("customerId", 0),
                arguments("description", null), arguments("description", "   "),
                arguments("description", "a".repeat(256)),
                arguments("amount", null), arguments("amount", 0), arguments("amount", -1),
                arguments("amount", new BigDecimal("0.001")), arguments("amount", 10000000000L),
                arguments("taxRate", null), arguments("taxRate", -1), arguments("taxRate", 101),
                arguments("taxRate", new BigDecimal("1.001")));
    }

    @ParameterizedTest
    @MethodSource("invalidFields")
    void rejectsInvalidFieldBeforeCallingService(String field, Object value) throws Exception {
        var body = json.createObjectNode().put("customerId", 2).put("description", "Mobile")
                .put("amount", 100).put("taxRate", 18);
        if (value == null) {
            body.remove(field);
        } else {
            body.set(field, json.valueToTree(value));
        }
        mvc.perform(post("/orders").contentType("application/json").content(json.writeValueAsBytes(body)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields." + field).isNotEmpty());
        verifyNoInteractions(orders);
    }

    @Test
    void rejectsMalformedJson() throws Exception {
        mvc.perform(post("/orders").contentType("application/json").content("{"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Check the JSON body and field types"));
        verifyNoInteractions(orders);
    }

    @Test
    void readsOrderById() throws Exception {
        when(orders.getOrder(42L)).thenReturn(RESPONSE);
        mvc.perform(get("/orders/42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.status").value("PLACED"));
    }

    @Test
    void reportsUnknownOrder() throws Exception {
        when(orders.getOrder(99L)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found with id 99"));
        mvc.perform(get("/orders/99")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Order not found with id 99"));
    }

    @Test
    void rejectsNonNumericId() throws Exception {
        mvc.perform(get("/orders/abc")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid value for id"));
        verifyNoInteractions(orders);
    }
}
