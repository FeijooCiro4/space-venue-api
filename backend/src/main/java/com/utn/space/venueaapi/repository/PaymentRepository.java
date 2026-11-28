package com.utn.space.venueaapi.repository;

import com.utn.space.venueaapi.model.PaymentModel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentRepository extends JpaRepository<PaymentModel,Long> {
    boolean existsByReservation_Id(Integer idReservation);
    // status es el estado de Mercado Pago ("approved", "rejected", "refunded", ...)
    boolean existsByReservation_IdAndStatus(Integer idReservation, String status);

    // Una reserva puede tener varios intentos de pago: este es el aprobado (debería haber uno solo)
    Optional<PaymentModel> findFirstByReservation_IdAndStatusOrderByCreatedAtAsc(Integer idReservation, String status);

    List<PaymentModel> findAllByReservation_Id(Integer idReservation);
}
