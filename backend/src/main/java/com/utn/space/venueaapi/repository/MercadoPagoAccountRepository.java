package com.utn.space.venueaapi.repository;

import com.utn.space.venueaapi.model.MercadoPagoAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface MercadoPagoAccountRepository extends JpaRepository<MercadoPagoAccount, Integer> {
    Optional<MercadoPagoAccount> findByConsumer_IdConsumer(Integer idConsumer);

    Optional<MercadoPagoAccount> findByMpUserId(Long mpUserId);

    boolean existsByConsumer_IdConsumer(Integer idConsumer);

    // Cuentas cuyo token vence antes de esa fecha (para renovarlo)
    List<MercadoPagoAccount> findAllByExpiresAtBefore(LocalDateTime limit);
}
