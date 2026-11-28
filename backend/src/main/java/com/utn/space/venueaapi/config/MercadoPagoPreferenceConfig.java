package com.utn.space.venueaapi.config;

import com.mercadopago.MercadoPagoConfig;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;

// Token por defecto del SDK: el de la plataforma. Los pagos de reservas NO lo usan: se crean y consultan
// con el token del oferente dueño del espacio (ver MercadoPagoAccountService.requestOptionsFor)
@Slf4j
@Configuration
@RequiredArgsConstructor
public class MercadoPagoPreferenceConfig {

    private final MercadoPagoProperties properties;

    @PostConstruct
    public void init() {
        String accessToken = properties.getAccessToken();
        if (isBlank(accessToken)) {
            log.warn("[MercadoPago] MP_ACCESS_TOKEN no configurado. Los pagos no van a funcionar.");
        } else {
            MercadoPagoConfig.setAccessToken(accessToken);
        }
        if (isBlank(properties.getClientId()) || isBlank(properties.getClientSecret()) || isBlank(properties.getOauthRedirectUri())) {
            log.warn("[MercadoPago] Falta MP_CLIENT_ID, MP_CLIENT_SECRET o MP_OAUTH_REDIRECT_URI: los oferentes no van a poder conectar su cuenta.");
        }
        if (isBlank(properties.getTokenEncryptionKey())) {
            log.warn("[MercadoPago] Falta MP_TOKEN_ENCRYPTION_KEY: no se van a poder guardar las cuentas conectadas.");
        }
        // Con la API de Orders la URL de los avisos no se manda en cada pago: se configura en el panel de la aplicación.
        // Sin avisos igual funciona: el pago se consulta cuando el cliente vuelve del checkout (payment-sync)
        if (!isBlank(properties.getNotificationUrl())) {
            log.info("[MercadoPago] Webhooks: en la aplicación de Mercado Pago configurá la URL {} con el evento \"Order (Mercado Pago)\".",
                    properties.getNotificationUrl());
        }
        if (isBlank(properties.getWebhookSecret())) {
            log.warn("[MercadoPago] Falta MP_WEBHOOK_SECRET: no se valida la firma de las notificaciones.");
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
