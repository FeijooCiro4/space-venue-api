package com.utn.space.venueaapi.repository;

import com.utn.space.venueaapi.model.ClientRating;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ClientRatingRepository extends JpaRepository<ClientRating, Integer> {
    Optional<ClientRating> findByIdClientRatingAndIsActiveTrue(Integer idClientRating);

    Optional<ClientRating> findByReservation_IdAndIsActiveTrue(Integer reservationId);

    boolean existsByReservation_IdAndIsActiveTrue(Integer reservationId);

    @Query("""
            SELECT r FROM ClientRating r
            WHERE r.isActive = true
            ORDER BY r.updatedAt DESC
            """)
    List<ClientRating> findAllActive();

    @Query("""
            SELECT r FROM ClientRating r
            WHERE r.isActive = true
              AND (:offererId IS NULL OR r.reservation.space.consumerOwner.idConsumer = :offererId)
              AND (:clientId IS NULL OR r.client.idConsumer = :clientId)
            ORDER BY r.updatedAt DESC
            """)
    List<ClientRating> findActiveForOffererAndClient(
            @Param("offererId") Integer offererId,
            @Param("clientId") Integer clientId
    );
}
