package com.utn.space.venueaapi.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Configuración de Mercado Pago (marketplace). Todo se carga por variables de entorno (ver application.properties).
 * Siempre se usan credenciales de prueba (sandbox).
 */
@Component
@ConfigurationProperties(prefix = "app.mercadopago")
@Getter
@Setter
public class MercadoPagoProperties {
    // Access token de prueba de la cuenta de la plataforma (la dueña de la aplicación en Mercado Pago)
    private String accessToken;
    // Credenciales de la aplicación, para la conexión de cuentas de los oferentes (OAuth)
    private String clientId;
    private String clientSecret;
    // URL del front a la que Mercado Pago vuelve después de que el oferente autoriza. Debe coincidir
    // exactamente con la cargada en la aplicación de Mercado Pago
    private String oauthRedirectUri;
    // URL pública del webhook de pagos (la que Mercado Pago llama para avisar de un pago)
    private String notificationUrl;
    // Clave secreta de las notificaciones (Webhooks) para validar la cabecera x-signature. Vacía = no se valida
    private String webhookSecret;
    // Clave AES de 32 bytes en base64 para cifrar los tokens de los oferentes en la base de datos
    private String tokenEncryptionKey;
    // Manda test_token=true al pedir los tokens del oferente (pide credenciales de prueba). Si la aplicación se creó
    // con una cuenta de prueba, sus credenciales ya son de sandbox y puede hacer falta ponerlo en false
    private boolean oauthTestToken = true;
    // Si es false, la comisión no se le manda a Mercado Pago (marketplace_fee) pero se sigue usando para calcular
    // los reembolsos. En sandbox Mercado Pago rechaza los pagos con marketplace_fee ("No pudimos procesar tu pago")
    private boolean sendMarketplaceFee = true;
    // Comisión de la plataforma, en porcentaje sobre el total pagado
    private BigDecimal marketplaceFeePercent = BigDecimal.TEN;
}
