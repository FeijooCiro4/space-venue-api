package com.utn.space.venueaapi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mercadopago.core.MPRequestOptions;
import com.utn.space.venueaapi.config.AppClock;
import com.utn.space.venueaapi.config.MercadoPagoProperties;
import com.utn.space.venueaapi.exceptions.InvalidDataException;
import com.utn.space.venueaapi.model.Consumer;
import com.utn.space.venueaapi.model.MercadoPagoAccount;
import com.utn.space.venueaapi.repository.MercadoPagoAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

// Cuentas de Mercado Pago de los oferentes: conexión por OAuth, guardado cifrado de los tokens,
// renovación y armado de las opciones de pedido para operar en nombre del oferente
@Slf4j
@Service
@RequiredArgsConstructor
public class MercadoPagoAccountService {
    private static final String AUTH_URL = "https://auth.mercadopago.com.ar/authorization";
    private static final String TOKEN_URL = "https://api.mercadopago.com/oauth/token";
    // Tiempo que tiene el oferente para autorizar en Mercado Pago y volver
    private static final Duration STATE_TTL = Duration.ofMinutes(15);
    // Se renuevan los tokens que vencen dentro de este plazo (duran ~180 días)
    private static final Duration REFRESH_BEFORE = Duration.ofDays(30);

    private final MercadoPagoAccountRepository accountRepository;
    private final MercadoPagoProperties properties;
    private final MercadoPagoTokenCipher cipher;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final SecureRandom random = new SecureRandom();

    // ------------------------------------------------ OAuth ------------------------------------------------

    // URL de Mercado Pago a la que se manda al oferente para que autorice a la plataforma.
    // El state lleva el id del usuario, un vencimiento y una firma: al volver se verifica que sea el mismo usuario
    public String authorizationUrl(Integer idConsumer) {
        requireOAuthConfig();
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String payload = idConsumer + "." + Instant.now().plus(STATE_TTL).getEpochSecond() + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
        String state = payload + "." + cipher.sign(payload);
        return AUTH_URL
                + "?client_id=" + enc(properties.getClientId())
                + "&response_type=code"
                + "&platform_id=mp"
                + "&state=" + enc(state)
                + "&redirect_uri=" + enc(properties.getOauthRedirectUri());
    }

    // Cambia el código que devolvió Mercado Pago por los tokens del oferente y los guarda.
    // Si ya tenía una cuenta conectada se reemplaza
    @Transactional
    public MercadoPagoAccount connect(Consumer consumer, String code, String state) {
        requireOAuthConfig();
        if (code == null || code.isBlank()) {
            throw new InvalidDataException("Mercado Pago no devolvió el código de autorización.");
        }
        verifyState(state, consumer.getIdConsumer());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("client_id", properties.getClientId());
        body.put("client_secret", properties.getClientSecret());
        body.put("grant_type", "authorization_code");
        body.put("code", code);
        body.put("redirect_uri", properties.getOauthRedirectUri());
        // Pide credenciales de prueba: todos los pagos de la app son de sandbox
        if (properties.isOauthTestToken()) body.put("test_token", true);
        JsonNode token = postToken(body);

        long mpUserId = token.path("user_id").asLong();
        if (mpUserId == 0) {
            throw new InvalidDataException("Mercado Pago no devolvió el usuario de la cuenta.");
        }
        accountRepository.findByMpUserId(mpUserId)
                .filter(other -> !other.getConsumer().getIdConsumer().equals(consumer.getIdConsumer()))
                .ifPresent(other -> {
                    throw new InvalidDataException("Esa cuenta de Mercado Pago ya está conectada a otro usuario.");
                });

        MercadoPagoAccount account = accountRepository.findByConsumer_IdConsumer(consumer.getIdConsumer())
                .orElseGet(MercadoPagoAccount::new);
        account.setConsumer(consumer);
        account.setConnectedAt(AppClock.now());
        applyToken(account, token);
        return accountRepository.save(account);
    }

    public Optional<MercadoPagoAccount> findByConsumer(Integer idConsumer) {
        return accountRepository.findByConsumer_IdConsumer(idConsumer);
    }

    public boolean isConnected(Integer idConsumer) {
        return accountRepository.existsByConsumer_IdConsumer(idConsumer);
    }

    @Transactional
    public void delete(MercadoPagoAccount account) {
        accountRepository.delete(account);
    }

    // ------------------------------------- Operar en nombre del oferente -------------------------------------

    // Opciones de pedido del SDK con el token del oferente. Lanza InvalidDataException si no tiene cuenta conectada
    @Transactional
    public MPRequestOptions requestOptionsFor(Consumer owner) {
        MercadoPagoAccount account = accountRepository.findByConsumer_IdConsumer(owner.getIdConsumer())
                .orElseThrow(() -> new InvalidDataException("El dueño del espacio no tiene una cuenta de Mercado Pago conectada."));
        return requestOptionsFor(account);
    }

    @Transactional
    public MPRequestOptions requestOptionsFor(MercadoPagoAccount account) {
        if (account.getExpiresAt() != null && account.getExpiresAt().isBefore(AppClock.now().plusHours(1))) {
            refresh(account);
        }
        return MPRequestOptions.builder().accessToken(cipher.decrypt(account.getAccessTokenEncrypted())).build();
    }

    public Optional<MercadoPagoAccount> findByMpUserId(Long mpUserId) {
        return mpUserId == null ? Optional.empty() : accountRepository.findByMpUserId(mpUserId);
    }

    // ------------------------------------------- Renovación -------------------------------------------

    // Una vez por día renueva los tokens que están por vencer
    @Scheduled(fixedRate = 24 * 60 * 60 * 1000L, initialDelay = 60_000L)
    @Transactional
    public void refreshExpiringTokens() {
        if (properties.getClientId() == null || properties.getClientId().isBlank()) return;
        for (MercadoPagoAccount account : accountRepository.findAllByExpiresAtBefore(AppClock.now().plus(REFRESH_BEFORE))) {
            try {
                refresh(account);
            } catch (Exception e) {
                log.warn("No se pudo renovar el token de Mercado Pago de la cuenta {}: {}", account.getId(), e.getMessage());
            }
        }
    }

    private void refresh(MercadoPagoAccount account) {
        if (account.getRefreshTokenEncrypted() == null) {
            throw new InvalidDataException("La cuenta de Mercado Pago venció. El dueño tiene que volver a conectarla.");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("client_id", properties.getClientId());
        body.put("client_secret", properties.getClientSecret());
        body.put("grant_type", "refresh_token");
        body.put("refresh_token", cipher.decrypt(account.getRefreshTokenEncrypted()));
        if (properties.isOauthTestToken()) body.put("test_token", true);
        applyToken(account, postToken(body));
        accountRepository.save(account);
        log.info("Token de Mercado Pago renovado para la cuenta {}", account.getId());
    }

    // ------------------------------------------- Auxiliares -------------------------------------------

    private void applyToken(MercadoPagoAccount account, JsonNode token) {
        String accessToken = token.path("access_token").asText(null);
        if (accessToken == null || accessToken.isBlank()) {
            throw new InvalidDataException("Mercado Pago no devolvió un token de acceso.");
        }
        account.setMpUserId(token.path("user_id").asLong(account.getMpUserId() == null ? 0 : account.getMpUserId()));
        account.setAccessTokenEncrypted(cipher.encrypt(accessToken));
        String refreshToken = token.path("refresh_token").asText(null);
        if (refreshToken != null && !refreshToken.isBlank()) {
            account.setRefreshTokenEncrypted(cipher.encrypt(refreshToken));
        }
        account.setPublicKey(token.path("public_key").asText(null));
        account.setLiveMode(token.path("live_mode").asBoolean(false));
        long expiresIn = token.path("expires_in").asLong(0);
        account.setExpiresAt(expiresIn > 0 ? AppClock.now().plusSeconds(expiresIn) : null);
        account.setUpdatedAt(AppClock.now());
    }

    private JsonNode postToken(Map<String, Object> body) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(TOKEN_URL))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                log.warn("Mercado Pago rechazó el pedido de token ({}): {}", response.statusCode(), response.body());
                throw new InvalidDataException("Mercado Pago rechazó la autorización. Volvé a intentar conectar la cuenta.");
            }
            return mapper.readTree(response.body());
        } catch (InvalidDataException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Se interrumpió la comunicación con Mercado Pago.", e);
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo comunicar con Mercado Pago: " + e.getMessage(), e);
        }
    }

    private void verifyState(String state, Integer idConsumer) {
        String invalid = "La autorización de Mercado Pago no es válida o venció. Volvé a intentar conectar la cuenta.";
        if (state == null) throw new InvalidDataException(invalid);
        int lastDot = state.lastIndexOf('.');
        if (lastDot < 0) throw new InvalidDataException(invalid);
        String payload = state.substring(0, lastDot);
        if (!cipher.verify(payload, state.substring(lastDot + 1))) throw new InvalidDataException(invalid);
        String[] parts = payload.split("\\.");
        if (parts.length != 3) throw new InvalidDataException(invalid);
        try {
            if (!Integer.valueOf(parts[0]).equals(idConsumer)) throw new InvalidDataException(invalid);
            if (Instant.now().getEpochSecond() > Long.parseLong(parts[1])) throw new InvalidDataException(invalid);
        } catch (NumberFormatException e) {
            throw new InvalidDataException(invalid);
        }
    }

    private void requireOAuthConfig() {
        if (blank(properties.getClientId()) || blank(properties.getClientSecret()) || blank(properties.getOauthRedirectUri())) {
            throw new InvalidDataException("La conexión con Mercado Pago no está configurada en el servidor (faltan MP_CLIENT_ID, MP_CLIENT_SECRET o MP_OAUTH_REDIRECT_URI).");
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    // Para el front: estado de la cuenta conectada sin exponer tokens
    public static Map<String, Object> toStatus(Optional<MercadoPagoAccount> account) {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("connected", account.isPresent());
        account.ifPresent(a -> {
            status.put("mpUserId", a.getMpUserId());
            status.put("connectedAt", a.getConnectedAt());
            status.put("expiresAt", a.getExpiresAt());
            status.put("liveMode", a.getLiveMode());
        });
        return status;
    }
}
