package com.utn.space.venueaapi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

// API de Orders de Mercado Pago (/v1/orders) con el token del vendedor.
// Se usa en lugar de Preferences + /v1/payments porque los tokens APP_USR- de los usuarios de prueba no pueden
// crear pagos ni reembolsos en /v1/payments ("Unauthorized use of live credentials"), y en /v1/orders sí.
// Se llama por HTTP directo: el SDK 3.2.0 no tiene el campo config.online.auto_return
@Component
public class MercadoPagoOrdersClient {
    private static final String BASE_URL = "https://api.mercadopago.com/v1/orders";

    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    // Error de la API de Mercado Pago, con el código HTTP y la respuesta (donde está el motivo)
    public static class ApiException extends RuntimeException {
        private final int status;

        public ApiException(int status, String body) {
            super("HTTP " + status + " " + body);
            this.status = status;
        }

        public int getStatus() {
            return status;
        }
    }

    public JsonNode create(Map<String, Object> body, String accessToken, String idempotencyKey) {
        return send(HttpRequest.newBuilder(URI.create(BASE_URL))
                .header("X-Idempotency-Key", idempotencyKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json(body))), accessToken);
    }

    public JsonNode get(String orderId, String accessToken) {
        return send(HttpRequest.newBuilder(URI.create(BASE_URL + "/" + encode(orderId))).GET(), accessToken);
    }

    // Reembolso parcial (o total, si amount es todo lo pagado) de una transacción (PAY...) de la orden
    public JsonNode refund(String orderId, String transactionId, BigDecimal amount, String accessToken, String idempotencyKey) {
        Map<String, Object> body = Map.of("transactions", List.of(Map.of(
                "id", transactionId,
                "amount", amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString())));
        return send(HttpRequest.newBuilder(URI.create(BASE_URL + "/" + encode(orderId) + "/refund"))
                .header("X-Idempotency-Key", idempotencyKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json(body))), accessToken);
    }

    private JsonNode send(HttpRequest.Builder builder, String accessToken) {
        HttpRequest request = builder
                .header("Authorization", "Bearer " + accessToken)
                .timeout(Duration.ofSeconds(20))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new ApiException(response.statusCode(), response.body());
            }
            return mapper.readTree(response.body());
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo comunicar con Mercado Pago: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Se interrumpió la comunicación con Mercado Pago", e);
        }
    }

    private String json(Object body) {
        try {
            return mapper.writeValueAsString(body);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
