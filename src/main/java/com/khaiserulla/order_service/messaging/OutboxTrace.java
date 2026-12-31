package com.khaiserulla.order_service.messaging;

import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Carries the trace across the outbox's delay. The service saves current() with the row,
// and the relay sends inside resume(...), so the publish belongs to the original request's trace.
// Without the OpenTelemetry agent there is no trace: current() returns null and resume() does nothing.
public final class OutboxTrace {
    private static final String HEADER = "traceparent";

    private static final TextMapGetter<String> FROM_STRING = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(String carrier) {
            return List.of(HEADER);
        }

        @Override
        public String get(String carrier, String key) {
            return HEADER.equals(key) ? carrier : null;
        }
    };

    private OutboxTrace() {}

    // The current trace as a W3C traceparent, e.g. 00-<trace id>-<span id>-01, or null if there is none
    public static String current() {
        Map<String, String> headers = new HashMap<>();
        W3CTraceContextPropagator.getInstance().inject(Context.current(), headers, Map::put);
        return headers.get(HEADER);
    }

    // Makes the saved trace current until the returned scope is closed
    public static Scope resume(String traceparent) {
        if (traceparent == null || traceparent.isBlank()) {
            return Scope.noop();
        }
        return W3CTraceContextPropagator.getInstance()
                .extract(Context.current(), traceparent, FROM_STRING)
                .makeCurrent();
    }
}
