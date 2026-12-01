package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.config.MercadoPagoProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

// Valida la firma (cabecera x-signature) de las notificaciones de Mercado Pago.
// Manifiesto firmado: "id:{data.id};request-id:{x-request-id};ts:{ts};" con HMAC-SHA256 y la clave secreta de Webhooks.
// Aunque la firma falte, el pago igual se consulta a Mercado Pago antes de cambiar nada (ver PaymentServiceImpl)
@Component
@RequiredArgsConstructor
public class MercadoPagoWebhookValidator {
    public enum Result { VALID, INVALID, NOT_CHECKED }

    private final MercadoPagoProperties properties;

    public Result validate(String xSignature, String xRequestId, String dataId) {
        String secret = properties.getWebhookSecret();
        if (secret == null || secret.isBlank() || xSignature == null || xSignature.isBlank()) {
            return Result.NOT_CHECKED;
        }
        String ts = null;
        String v1 = null;
        for (String part : xSignature.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) continue;
            if (kv[0].equals("ts")) ts = kv[1];
            if (kv[0].equals("v1")) v1 = kv[1];
        }
        if (ts == null || v1 == null) return Result.INVALID;

        StringBuilder manifest = new StringBuilder();
        if (dataId != null && !dataId.isBlank()) manifest.append("id:").append(dataId.toLowerCase(Locale.ROOT)).append(';');
        if (xRequestId != null && !xRequestId.isBlank()) manifest.append("request-id:").append(xRequestId).append(';');
        manifest.append("ts:").append(ts).append(';');

        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = HexFormat.of().formatHex(mac.doFinal(manifest.toString().getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), v1.getBytes(StandardCharsets.UTF_8))
                    ? Result.VALID : Result.INVALID;
        } catch (Exception e) {
            return Result.INVALID;
        }
    }
}
