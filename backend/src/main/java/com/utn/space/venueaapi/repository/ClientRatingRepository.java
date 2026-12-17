package com.utn.space.venueaapi.repository;

import com.utn.space.venueaapi.model.ClientRating;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ClientRatingRepository extends JpaRepository<ClientRating, Integer> {
    Optional<ClientRating> findByIdClientRatingAndIsActiveTrue(Integer idClientRating);

    Optional<ClientRating> findByClient_IdConsumerAndOfferer_IdConsumer(
            Integer clientId, Integer offererId);

    Optional<ClientRating> findByClient_IdConsumerAndOfferer_IdConsumerAndIsActiveTrue(
            Integer clientId, Integer offererId);

    // Listado paginado de las calificaciones recibidas por un cliente.
    // offererId null = de cualquier autor; active null = activas y dadas de baja (admin).
    @Query("""
            SELECT r FROM ClientRating r
            WHERE r.client.idConsumer = :clientId
              AND (:offererId IS NULL OR r.offerer.idConsumer = :offererId)
              AND (:active IS NULL OR r.isActive = :active)
              AND (:score IS NULL OR r.score = :score)
            """)
    Page<ClientRating> findPageForClient(
            @Param("clientId") Integer clientId,
            @Param("offererId") Integer offererId,
            @Param("active") Boolean active,
            @Param("score") Byte score,
            Pageable pageable
    );

    @Query("""
            SELECT r FROM ClientRating r
            WHERE r.offerer.idConsumer = :offererId
              AND (:active IS NULL OR r.isActive = :active)
              AND (:score IS NULL OR r.score = :score)
            """)
    Page<ClientRating> findPageForOfferer(
            @Param("offererId") Integer offererId,
            @Param("active") Boolean active,
            @Param("score") Byte score,
            Pageable pageable
    );

    // Promedio y cantidad de calificaciones activas del cliente (no dependen de los filtros ni de la página)
    @Query("""
            SELECT AVG(r.score) FROM ClientRating r
            WHERE r.client.idConsumer = :clientId AND r.isActive = true
              AND (:offererId IS NULL OR r.reservation.space.consumerOwner.idConsumer = :offererId)
            """)
    Double averageActiveScore(@Param("clientId") Integer clientId, @Param("offererId") Integer offererId);

    @Query("""
            SELECT COUNT(r) FROM ClientRating r
            WHERE r.client.idConsumer = :clientId AND r.isActive = true
              AND (:offererId IS NULL OR r.reservation.space.consumerOwner.idConsumer = :offererId)
            """)
    long countActive(@Param("clientId") Integer clientId, @Param("offererId") Integer offererId);
}
