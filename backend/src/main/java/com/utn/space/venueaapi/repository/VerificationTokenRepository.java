package com.utn.space.venueaapi.repository;

import com.utn.space.venueaapi.model.VerificationToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface VerificationTokenRepository extends JpaRepository<VerificationToken, String> {
    Optional<VerificationToken> findByTokenHash(String tokenHash);
    void deleteByCredential_Username(String username);
}
