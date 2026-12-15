package com.utn.space.venueaapi.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class EmailVerificationRateLimitRepository {
    private final JdbcTemplate jdbcTemplate;

    public void insertIfAbsent(String emailHash, long eligibleAt) {
        jdbcTemplate.update("""
                INSERT IGNORE INTO email_verification_resend_limits (email_hash, last_sent_at)
                VALUES (?, ?)
                """, emailHash, eligibleAt);
    }

    public int tryAcquire(String emailHash, long now, long eligibleAt) {
        return jdbcTemplate.update("""
                UPDATE email_verification_resend_limits
                SET last_sent_at = ?
                WHERE email_hash = ? AND last_sent_at <= ?
                """, now, emailHash, eligibleAt);
    }

    public Optional<Long> findLastSentAt(String emailHash) {
        return jdbcTemplate.query("""
                SELECT last_sent_at
                FROM email_verification_resend_limits
                WHERE email_hash = ?
                FOR UPDATE
                """, resultSet -> resultSet.next()
                ? Optional.of(resultSet.getLong("last_sent_at"))
                : Optional.empty(), emailHash);
    }

    public void markSent(String emailHash, long now) {
        jdbcTemplate.update("""
                INSERT INTO email_verification_resend_limits (email_hash, last_sent_at)
                VALUES (?, ?)
                ON DUPLICATE KEY UPDATE last_sent_at = VALUES(last_sent_at)
                """, emailHash, now);
    }
}
