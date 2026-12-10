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

    Optional<ClientRating> findByReservation_IdAndIsActiveTrue(Integer reservationId);

    Optional<ClientRating> findByReservation_IdAndIsActiveFalse(Integer reservationId);

    @Query("""
            SELECT COUNT(r) > 0 FROM ClientRating r
            WHERE r.client.idConsumer = :clientId
              AND r.reservation.space.idSpace = :spaceId
              AND r.isActive = true
            """)
    boolean existsActiveByClientAndSpace(
            @Param("clientId") Integer clientId,
            @Param("spaceId") Integer spaceId
    );


    // Listado paginado de las calificaciones de un cliente. offererId null = de cualquier oferente (admin);
    // active null = activas y dadas de baja (solo lo usa el admin). El orden lo arma el Pageable (score, createdAt)
    @Query("""
            SELECT r FROM ClientRating r
            WHERE r.client.idConsumer = :clientId
              AND (:offererId IS NULL OR r.reservation.space.consumerOwner.idConsumer = :offererId)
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
