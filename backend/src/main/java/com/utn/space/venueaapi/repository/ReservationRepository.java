package com.utn.space.venueaapi.repository;

import com.utn.space.venueaapi.model.Reservation;
import com.utn.space.venueaapi.model.ReservationStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface ReservationRepository extends JpaRepository<Reservation,Integer> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Reservation r WHERE r.id = :id")
    Optional<Reservation> findByIdForUpdate(@Param("id") Integer id);


    // Evita que dos personas puedan reservar el mismo espacio al mismo tiempo
    @Query("SELECT COUNT(r) > 0 FROM Reservation r WHERE r.space.idSpace = :idSpace " +
            "AND r.status != 'CANCELLED' " + // Excluir las canceladas
            "AND (:fromDate < r.untilDate AND :untilDate > r.fromDate)")
    boolean existsOverlappingReservation(@Param("idSpace") Integer idSpace,
                                         @Param("fromDate") LocalDateTime fromDate,
                                         @Param("untilDate") LocalDateTime untilDate);

    List<Reservation> findAllByConsumer_IdConsumer(Integer idConsumer);

    boolean existsByConsumer_IdConsumerAndSpace_ConsumerOwner_IdConsumer(Integer clientId, Integer offererId);

    // Reservas activas de un espacio que se solapan con el rango [from, to), en orden cronológico.
    // Usado por el calendario de disponibilidad.
    @Query("""
    SELECT r FROM Reservation r
    WHERE r.space.idSpace = :idSpace
      AND r.isActive = true
      AND r.status IN :statuses
      AND r.fromDate < :to
      AND r.untilDate > :from
    ORDER BY r.fromDate
    """)
    List<Reservation> findCalendarReservations(@Param("idSpace") Integer idSpace,
                                               @Param("from") LocalDateTime from,
                                               @Param("to") LocalDateTime to,
                                               @Param("statuses") List<ReservationStatus> statuses);
    List<Reservation> findAllBySpace_IdSpace(Integer idSpace);

    // Cuenta las reservas completadas o confirmadas de un usuario en un espacio específico
    @Query("SELECT COUNT(r) FROM Reservation r WHERE r.consumer.idConsumer = :idConsumer " +
            "AND r.space.idSpace = :idSpace " +
            "AND (r.status = 'CONFIRMED' OR r.status = 'COMPLETED')")
    long countCompletedReservationsByConsumerAndSpace(@Param("idConsumer") Integer idConsumer,
                                                      @Param("idSpace") Integer idSpace);

    // Verifica si un usuario tiene reservas activas en un espacio específico con ciertos estados
    @Query("""
    SELECT CASE WHEN COUNT(r) > 0 THEN true ELSE false END
    FROM Reservation r
    WHERE r.consumer.idConsumer = :consumerId
      AND r.space.idSpace = :spaceId
      AND r.isActive = true
      AND r.status IN :statuses
    """)
    boolean existsActiveReservationByConsumerAndSpaceAndStatusIn(
            @Param("consumerId") Integer consumerId,
            @Param("spaceId") Integer spaceId,
            @Param("statuses") List<ReservationStatus> statuses
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    UPDATE Reservation r
    SET r.status = :newStatus
    WHERE r.status = :currentStatus
      AND r.isActive = true
      AND r.fromDate <= :now
      AND r.untilDate > :now
    """)
    int updateStartedReservations(
            @Param("currentStatus") ReservationStatus currentStatus,
            @Param("newStatus") ReservationStatus newStatus,
            @Param("now") LocalDateTime now
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
    UPDATE Reservation r
    SET r.status = :newStatus
    WHERE r.status IN :eligibleStatuses
      AND r.isActive = true
      AND r.untilDate <= :now
    """)
    int updateFinishedReservations(
            @Param("eligibleStatuses") List<ReservationStatus> eligibleStatuses,
            @Param("newStatus") ReservationStatus newStatus,
            @Param("now") LocalDateTime now
    );

    @Query("""
    SELECT r.id FROM Reservation r
    WHERE r.status = :status
      AND r.isActive = true
      AND r.fromDate < :now
    """)
    List<Integer> findExpiredTentativeReservationIds(
            @Param("status") ReservationStatus status,
            @Param("now") LocalDateTime now
    );

    @Query("""
SELECT r FROM Reservation r
WHERE r.space.consumerOwner.idConsumer = :idOwner
  AND r.isActive = true
  AND (:idSpace IS NULL OR r.space.idSpace = :idSpace)
  AND (:status  IS NULL OR r.status = :status)
  AND LOWER(r.title) LIKE LOWER(CONCAT('%', :title, '%'))
  AND (:from    IS NULL OR r.untilDate > :from)
  AND (:to      IS NULL OR r.fromDate  < :to)
ORDER BY r.fromDate DESC, r.id DESC
""")
    Page<Reservation> findOwnerReservations(
            @Param("idOwner") Integer idOwner,
            @Param("idSpace") Integer idSpace,
            @Param("status") ReservationStatus status,
            @Param("title") String title,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            Pageable pageable);

    // "Mis reservas" (idConsumer) o reservas de un espacio (idSpace): el servicio siempre manda uno de los dos.
    // Filtros opcionales: estado, día que ocupa la reserva [from, to) y texto (título, nombre del espacio o número)
    String LIST_FILTERS = """
            SELECT r FROM Reservation r
            WHERE (:idConsumer IS NULL OR r.consumer.idConsumer = :idConsumer)
              AND (:idSpace IS NULL OR r.space.idSpace = :idSpace)
              AND (:status IS NULL OR r.status = :status)
              AND (:from IS NULL OR (r.untilDate > :from AND r.fromDate < :to))
              AND (:text IS NULL
                   OR LOWER(r.title) LIKE LOWER(CONCAT('%', :text, '%'))
                   OR LOWER(r.space.nameSpace) LIKE LOWER(CONCAT('%', :text, '%'))
                   OR CAST(r.id AS String) = :text)
            """;

    // El orden llega en el Pageable (sort=id,desc, sort=finalPrice,desc, etc.)
    @Query(LIST_FILTERS)
    Page<Reservation> findPage(@Param("idConsumer") Integer idConsumer,
                               @Param("idSpace") Integer idSpace,
                               @Param("status") ReservationStatus status,
                               @Param("from") LocalDateTime from,
                               @Param("to") LocalDateTime to,
                               @Param("text") String text,
                               Pageable pageable);

    // Mismos filtros con orden fijo: primero las que no terminaron (la más próxima arriba)
    // y después las pasadas (la más reciente arriba)
    @Query(LIST_FILTERS + """
            ORDER BY CASE WHEN r.untilDate >= :now THEN 0 ELSE 1 END,
                     CASE WHEN r.untilDate >= :now THEN r.fromDate END ASC,
                     r.fromDate DESC, r.id DESC
            """)
    Page<Reservation> findPageUpcomingFirst(@Param("idConsumer") Integer idConsumer,
                                            @Param("idSpace") Integer idSpace,
                                            @Param("status") ReservationStatus status,
                                            @Param("from") LocalDateTime from,
                                            @Param("to") LocalDateTime to,
                                            @Param("text") String text,
                                            @Param("now") LocalDateTime now,
                                            Pageable pageable);

    // Reservas aceptadas por el dueño que el cliente no pagó a tiempo
    @Query("""
    SELECT r.id FROM Reservation r
    WHERE r.status = com.utn.space.venueaapi.model.ReservationStatus.PENDING_PAYMENT
      AND r.isActive = true
      AND (r.paymentDeadline IS NULL OR r.paymentDeadline <= :now OR r.fromDate <= :now)
    """)
    List<Integer> findExpiredPendingPaymentIds(@Param("now") LocalDateTime now);

    // Reservas canceladas con un reembolso que todavía no se pudo hacer en Mercado Pago
    @Query("""
    SELECT r.id FROM Reservation r
    WHERE r.status = com.utn.space.venueaapi.model.ReservationStatus.CANCELLED
      AND r.refundPending = true
    """)
    List<Integer> findPendingRefundIds();

    // Reservas activas de los espacios de un dueño en ciertos estados
    @Query("""
    SELECT r FROM Reservation r
    WHERE r.space.consumerOwner.idConsumer = :idOwner
      AND r.isActive = true
      AND r.status IN :statuses
    """)
    List<Reservation> findActiveByOwnerAndStatusIn(@Param("idOwner") Integer idOwner,
                                                    @Param("statuses") List<ReservationStatus> statuses);

    // Reserva que tiene esa orden de Mercado Pago como la última creada para pagarla
    Optional<Reservation> findFirstByMpOrderId(String mpOrderId);

    // Guarda la última orden de Mercado Pago sin tocar el resto de la reserva
    @Transactional
    @Modifying
    @Query("UPDATE Reservation r SET r.mpOrderId = :orderId WHERE r.id = :id")
    void updateMpOrderId(@Param("id") Integer id, @Param("orderId") String orderId);
}
