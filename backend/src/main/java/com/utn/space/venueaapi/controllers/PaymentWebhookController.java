package com.utn.space.venueaapi.controllers;

import com.utn.space.venueaapi.service.IPaymentService;
import com.utn.space.venueaapi.service.MercadoPagoWebhookValidator;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Tag(name = "Pagos", description = "Notificaciones de Mercado Pago.")
@Slf4j
@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
public class PaymentWebhookController {

    private final IPaymentService paymentService;
    private final MercadoPagoWebhookValidator validator;

    // Ruta pública (la llama Mercado Pago, sin JWT). No se confía en el contenido del aviso:
    // el pago se consulta a Mercado Pago con el token del oferente antes de cambiar nada
    @PostMapping("/webhook")
    @Operation(
            summary = "Recibe una notificación de pago de Mercado Pago",
            description = """
                Ruta pública que llama Mercado Pago. Procesa avisos de órdenes (type "order", API de Orders) y de pagos
                (type "payment"). Acepta el formato Webhooks (type y data.id) y el viejo IPN (topic e id).
                Si está configurada la clave secreta, valida la cabecera x-signature. El estado del pago siempre se
                consulta a Mercado Pago. Responde 500 ante errores temporales para que Mercado Pago reintente.
                """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Notificación recibida"),
            @ApiResponse(responseCode = "401", description = "Firma inválida"),
            @ApiResponse(responseCode = "500", description = "Error temporal; Mercado Pago reintenta")
    })
    public ResponseEntity<Void> receiveWebhook(
            @Parameter(description = "Tipo del evento (Webhooks)") @RequestParam(value = "type", required = false) String type,
            @Parameter(description = "Id del recurso (Webhooks)") @RequestParam(value = "data.id", required = false) String dataId,
            @Parameter(description = "Tipo del evento (IPN)") @RequestParam(value = "topic", required = false) String topic,
            @Parameter(description = "Id del recurso (IPN)") @RequestParam(value = "id", required = false) String ipnId,
            @Parameter(description = "Id de la reserva, agregado por la app a la notification_url") @RequestParam(value = "rid", required = false) Integer rid,
            @RequestHeader(value = "x-signature", required = false) String xSignature,
            @RequestHeader(value = "x-request-id", required = false) String xRequestId,
            @RequestBody(required = false) Map<String, Object> body) {

        String currentTopic = type != null ? type : topic;
        String currentId = dataId != null ? dataId : ipnId;
        Long mpUserId = null;

        if (body != null) {
            if (body.get("type") instanceof String t) currentTopic = t;
            else if (body.get("topic") instanceof String t) currentTopic = t;
            if (body.get("data") instanceof Map<?, ?> data && data.get("id") != null) {
                currentId = String.valueOf(data.get("id"));
            }
            mpUserId = parseLong(body.get("user_id"));
        }

        boolean isOrder = "order".equals(currentTopic) && currentId != null && !currentId.isBlank();
        boolean isPayment = "payment".equals(currentTopic) && parseLong(currentId) != null;
        if (!isOrder && !isPayment) {
            return ResponseEntity.ok().build();
        }

        MercadoPagoWebhookValidator.Result signature = validator.validate(xSignature, xRequestId, dataId != null ? dataId : currentId);
        if (signature == MercadoPagoWebhookValidator.Result.INVALID) {
            log.warn("Aviso de Mercado Pago con firma inválida ({} {}). Se rechaza.", currentTopic, currentId);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        try {
            if (isOrder) {
                paymentService.processOrderNotification(currentId, mpUserId);
            } else {
                paymentService.processNotification(parseLong(currentId), mpUserId, rid);
            }
            return ResponseEntity.ok().build();
        } catch (Exception e) {
            log.error("Error al procesar el aviso de Mercado Pago ({} {})", currentTopic, currentId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    private static Long parseLong(Object value) {
        if (value == null) return null;
        try {
            return Long.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
