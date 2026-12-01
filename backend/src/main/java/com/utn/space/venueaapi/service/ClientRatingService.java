package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.exceptions.IdNotFoundException;
import com.utn.space.venueaapi.exceptions.InvalidDataException;
import com.utn.space.venueaapi.model.ClientRating;
import com.utn.space.venueaapi.model.Consumer;
import com.utn.space.venueaapi.model.Reservation;
import com.utn.space.venueaapi.model.ReservationStatus;
import com.utn.space.venueaapi.model.records.ClientRatingDTO;
import com.utn.space.venueaapi.repository.ClientRatingRepository;
import com.utn.space.venueaapi.repository.ReservationRepository;
import jakarta.transaction.Transactional;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

@Service
public class ClientRatingService {
    private final ClientRatingRepository clientRatingRepository;
    private final ReservationRepository reservationRepository;
    private final ConsumerService consumerService;

    public ClientRatingService(ClientRatingRepository clientRatingRepository,
                               ReservationRepository reservationRepository,
                               ConsumerService consumerService) {
        this.clientRatingRepository = clientRatingRepository;
        this.reservationRepository = reservationRepository;
        this.consumerService = consumerService;
    }

    @Transactional
    public ClientRatingDTO create(Integer reservationId, ClientRatingDTO dto) {
        Reservation reservation = validateReservationForRating(reservationId);
        validateSubmittedReservationId(reservationId, dto.idReservation());
        if (clientRatingRepository.existsByReservation_IdAndIsActiveTrue(reservationId)) {
            throw new InvalidDataException("Ya existe una calificación privada para esta reserva.");
        }

        validateScore(dto.score());
        Integer offererId = consumerService.getLoggedConsumerId();
        LocalDateTime now = LocalDateTime.now();

        ClientRating rating = new ClientRating();
        rating.setReservation(reservation);
        rating.setClient(reservation.getConsumer());
        rating.setOfferer(consumerService.findById(offererId));
        rating.setScore(dto.score());
        rating.setPrivateComment(normalizeComment(dto.privateComment()));
        rating.setCreatedAt(now);
        rating.setUpdatedAt(now);
        rating.setIsActive(true);

        return map(clientRatingRepository.save(rating));
    }

    @Transactional
    public ClientRatingDTO update(Integer reservationId, ClientRatingDTO dto) {
        validateReservationForRating(reservationId);
        validateSubmittedReservationId(reservationId, dto.idReservation());
        ClientRating rating = clientRatingRepository.findByReservation_IdAndIsActiveTrue(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la calificación privada", reservationId));
        if (!Objects.equals(dto.id(), rating.getId())) {
            throw new InvalidDataException("El identificador no corresponde a la calificación de esta reserva.");
        }
        validateRatingAccess(rating);
        validateScore(dto.score());

        rating.setScore(dto.score());
        rating.setPrivateComment(normalizeComment(dto.privateComment()));
        rating.setUpdatedAt(LocalDateTime.now());
        return map(clientRatingRepository.save(rating));
    }

    @Transactional
    public void delete(Integer reservationId) {
        validateReservationForRating(reservationId);
        ClientRating rating = clientRatingRepository.findByReservation_IdAndIsActiveTrue(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la calificación privada", reservationId));
        validateRatingAccess(rating);
        rating.setIsActive(false);
        rating.setUpdatedAt(LocalDateTime.now());
        clientRatingRepository.save(rating);
    }

    public ClientRatingDTO findByReservation(Integer reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la reserva", reservationId));
        ClientRating rating = clientRatingRepository.findByReservation_IdAndIsActiveTrue(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la calificación privada", reservationId));
        validateOwner(reservation);
        validateRatingAccess(rating);
        return map(rating);
    }

    public List<ClientRatingDTO> findForOwner(Integer reservationId) {
        Integer offererId = consumerService.getLoggedConsumerId();
        if (isAdmin()) {
            if (reservationId == null) {
                return clientRatingRepository.findAllActive().stream()
                        .map(this::map)
                        .toList();
            }
            return clientRatingRepository.findActiveForOwner(
                            findOwnerIdForReservation(reservationId),
                            reservationId
                    ).stream()
                    .map(this::map)
                    .toList();
        }
        return clientRatingRepository.findActiveForOwner(offererId, reservationId)
                .stream()
                .map(this::map)
                .toList();
    }

    private Integer findOwnerIdForReservation(Integer reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la reserva", reservationId));
        return reservation.getSpace().getConsumerOwner().getIdConsumer();
    }

    private Reservation validateReservationForRating(Integer reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la reserva", reservationId));
        if (!Boolean.TRUE.equals(reservation.getIsActive())) {
            throw new InvalidDataException("No se puede calificar una reserva inactiva.");
        }
        if (reservation.getStatus() != ReservationStatus.COMPLETED) {
            throw new InvalidDataException("Solo se pueden calificar reservas en estado COMPLETED.");
        }
        validateOwner(reservation);
        return reservation;
    }

    private void validateOwner(Reservation reservation) {
        if (isAdmin()) {
            return;
        }
        Integer offererId = consumerService.getLoggedConsumerId();
        Integer ownerId = reservation.getSpace().getConsumerOwner().getIdConsumer();
        if (!Objects.equals(offererId, ownerId)) {
            throw new AccessDeniedException("Solo el oferente dueño del espacio puede calificar al cliente.");
        }
    }

    private void validateRatingAccess(ClientRating rating) {
        if (isAdmin()) {
            return;
        }
        Integer offererId = consumerService.getLoggedConsumerId();
        if (!Objects.equals(rating.getOfferer().getIdConsumer(), offererId)) {
            throw new AccessDeniedException("Solo el oferente que creó la calificación puede modificarla.");
        }
    }

    private boolean isAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
    }

    private void validateScore(Byte score) {
        if (score == null || score < 1 || score > 5) {
            throw new InvalidDataException("La puntuación debe estar entre 1 y 5.");
        }
    }

    private void validateSubmittedReservationId(Integer reservationId, Integer submittedReservationId) {
        if (submittedReservationId != null && !Objects.equals(reservationId, submittedReservationId)) {
            throw new InvalidDataException("El identificador de la reserva no corresponde a la ruta solicitada.");
        }
    }

    private String normalizeComment(String comment) {
        if (comment == null) {
            return null;
        }
        String normalized = comment.trim();
        if (normalized.length() > 500) {
            throw new InvalidDataException("El comentario privado no puede superar los 500 caracteres.");
        }
        return normalized.isEmpty() ? null : normalized;
    }

    private ClientRatingDTO map(ClientRating rating) {
        Consumer client = rating.getClient();
        String clientName = ((client.getFirstname() == null ? "" : client.getFirstname()) + " "
                + (client.getLastname() == null ? "" : client.getLastname())).trim();
        if (clientName.isEmpty() && client.getCredentials() != null) {
            clientName = client.getCredentials().getUsername();
        }

        return new ClientRatingDTO(
                rating.getId(),
                rating.getReservation().getId(),
                client.getIdConsumer(),
                clientName,
                rating.getOfferer().getIdConsumer(),
                rating.getScore(),
                rating.getPrivateComment(),
                rating.getCreatedAt(),
                rating.getUpdatedAt()
        );
    }
}
