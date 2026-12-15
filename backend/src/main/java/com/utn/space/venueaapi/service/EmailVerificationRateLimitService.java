package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.exceptions.TooManyRequestsException;
import com.utn.space.venueaapi.repository.EmailVerificationRateLimitRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class EmailVerificationRateLimitService {
    private final EmailVerificationRateLimitRepository repository;

    @Value("${app.email-verification.resend-cooldown-seconds:60}")
    private long cooldownSeconds;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void acquire(String email) {
        if (cooldownSeconds < 1) {
            throw new IllegalStateException("El tiempo de espera para reenviar el correo debe ser positivo.");
        }
        long now = System.currentTimeMillis();
        long cooldownMillis = cooldownSeconds * 1_000;
        long eligibleAt = now - cooldownMillis;
        String emailHash = hashEmail(email);

        repository.insertIfAbsent(emailHash, eligibleAt);
        if (repository.tryAcquire(emailHash, now, eligibleAt) == 0) {
            long elapsedMillis = now - lastSent(emailHash, now);
            long retryAfter = Math.max(1, (cooldownMillis - elapsedMillis + 999) / 1_000);
            throw new TooManyRequestsException(retryAfter);
        }
    }

    @Transactional
    public void markSent(String email) {
        repository.markSent(hashEmail(email), System.currentTimeMillis());
    }

    private long lastSent(String emailHash, long fallback) {
        return repository.findLastSentAt(emailHash).orElse(fallback);
    }

    private static String hashEmail(String email) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(email.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no está disponible", e);
        }
    }
}
