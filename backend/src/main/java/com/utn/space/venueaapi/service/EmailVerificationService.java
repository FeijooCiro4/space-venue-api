package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.exceptions.InvalidDataException;
import com.utn.space.venueaapi.model.Consumer;
import com.utn.space.venueaapi.model.Credential;
import com.utn.space.venueaapi.model.VerificationToken;
import com.utn.space.venueaapi.repository.ConsumerRepository;
import com.utn.space.venueaapi.repository.CredentialRepository;
import com.utn.space.venueaapi.repository.VerificationTokenRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationService {
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final String VERIFICATION_SUBJECT = "Verificá tu cuenta de Space&Venue";
    private static final String GENERIC_RESEND_RESPONSE =
            "Si existe una cuenta pendiente para ese correo, enviaremos un nuevo enlace de verificación.";

    private final VerificationTokenRepository tokenRepository;
    private final CredentialRepository credentialRepository;
    private final ConsumerRepository consumerRepository;
    private final MailService mailService;
    private final EmailVerificationRateLimitService rateLimitService;

    @Value("${app.public-frontend-url:}")
    private String publicFrontendUrl;

    @Transactional
    public void sendVerificationEmail(Consumer consumer) {
        rateLimitService.markSent(consumer.getEmail());
        sendVerificationEmailForPendingConsumer(consumer);
    }

    private void sendVerificationEmailForPendingConsumer(Consumer consumer) {
        Credential credential = consumer.getCredentials();
        String rawToken = generateToken();
        tokenRepository.deleteByCredential_Username(credential.getUsername());

        VerificationToken token = new VerificationToken();
        token.setTokenHash(hash(rawToken));
        token.setCredential(credential);
        token.setExpiresAt(Instant.now().plus(24, ChronoUnit.HOURS));
        tokenRepository.save(token);

        try {
            mailService.send(
                    consumer.getEmail(),
                    VERIFICATION_SUBJECT,
                    "Para activar tu cuenta, abrí este enlace dentro de las próximas 24 horas:\n\n"
                            + verificationUrl(rawToken)
            );
        } catch (MailException e) {
            log.error("No se pudo enviar el correo de verificación para '{}'", credential.getUsername(), e);
        }
    }

    @Transactional
    public void verify(String rawToken) {
        VerificationToken token = tokenRepository.findByTokenHash(hash(rawToken))
                .orElseThrow(() -> new InvalidDataException("El enlace de verificación no es válido o ya fue utilizado."));

        if (!token.getExpiresAt().isAfter(Instant.now())) {
            throw new InvalidDataException("El enlace de verificación venció. Solicitá uno nuevo.");
        }

        Credential credential = token.getCredential();
        credential.setEmailVerified(true);
        credentialRepository.save(credential);
        tokenRepository.delete(token);
    }

    @Transactional
    public String resend(String email) {
        rateLimitService.acquire(email);
        List<Consumer> consumers = consumerRepository.findAllByEmailIgnoreCase(email);
        consumers.forEach(consumer -> {
            Credential credential = consumer.getCredentials();
            if (Boolean.TRUE.equals(credential.getIsActive())
                    && !Boolean.TRUE.equals(credential.getEmailVerified())) {
                sendVerificationEmailForPendingConsumer(consumer);
            }
        });
        return GENERIC_RESEND_RESPONSE;
    }

    private String verificationUrl(String rawToken) {
        if (publicFrontendUrl == null || publicFrontendUrl.isBlank()) {
            throw new MailSendException("Falta configurar APP_PUBLIC_FRONTEND_URL para construir el enlace de verificación.");
        }
        return publicFrontendUrl.replaceAll("/+$", "")
                + "/verificar-email?token="
                + java.net.URLEncoder.encode(rawToken, StandardCharsets.UTF_8);
    }

    private static String generateToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no está disponible", e);
        }
    }
}
