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
import org.springframework.beans.factory.annotation.Autowired;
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

    @Autowired
    public ClientRatingService(ClientRatingRepository clientRatingRepository,
                               ReservationRepository reservationRepository,
                               ConsumerService consumerService) {
        this.clientRatingRepository = clientRatingRepository;
        this.reservationRepository = reservationRepository;
        this.consumerService = consumerService;
    }

    /**
     * Registra una calificación para el cliente de una reserva completada.
     * El cliente y el oferente se obtienen de la reserva y de la sesión autenticada.
     */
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

    /**
     * Actualiza la puntuación y el comentario, permitiendo cambios solo al autor o a un administrador.
     */
    @Transactional
    public ClientRatingDTO update(Integer reservationId, ClientRatingDTO dto) {
        validateReservationForRating(reservationId);
        validateSubmittedReservationId(reservationId, dto.idReservation());
        ClientRating rating = clientRatingRepository.findByReservation_IdAndIsActiveTrue(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la calificación privada", reservationId));
        if (!Objects.equals(dto.idClientRating(), rating.getIdClientRating())) {
            throw new InvalidDataException("El identificador no corresponde a la calificación de esta reserva.");
        }
        validateRatingAccess(rating);
        validateScore(dto.score());

        rating.setScore(dto.score());
        rating.setPrivateComment(normalizeComment(dto.privateComment()));
        rating.setUpdatedAt(LocalDateTime.now());
        return map(clientRatingRepository.save(rating));
    }

    /**
     * Desactiva la calificación sin eliminar el registro, conservando su historial.
     */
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

    /**
     * Busca la calificación de una reserva y comprueba que quien consulta tenga acceso privado.
     */
    public ClientRatingDTO findByReservation(Integer reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la reserva", reservationId));
        ClientRating rating = clientRatingRepository.findByReservation_IdAndIsActiveTrue(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la calificación privada", reservationId));
        validateOwner(reservation);
        validateRatingAccess(rating);
        return map(rating);
    }

    /**
     * Lista de calificaciones activas de las reservas del oferente autenticado; los administradores
     * pueden listar todas o filtrar por una reserva.
     */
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

    /**
     * Obtiene el dueño del espacio de una reserva, usado para aplicar el filtro de administrador.
     */
    private Integer findOwnerIdForReservation(Integer reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la reserva", reservationId));
        return reservation.getSpace().getConsumerOwner().getIdConsumer();
    }

    /**
     * Exige que la reserva exista, esté activa, completada y pertenezca al oferente autenticado.
     */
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

    /**
     * Permite continuar a administradores; para los demás, verifica que sean dueños del espacio.
     */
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

    /**
     * Restringe la lectura, edición y baja al autor de la calificación o a un administrador.
     */
    private void validateRatingAccess(ClientRating rating) {
        if (isAdmin()) {
            return;
        }
        Integer offererId = consumerService.getLoggedConsumerId();
        if (!Objects.equals(rating.getOfferer().getIdConsumer(), offererId)) {
            throw new AccessDeniedException("Solo el oferente que creó la calificación puede modificarla.");
        }
    }

    /**
     * Indica si el usuario autenticado tiene la autoridad de administrador.
     */
    private boolean isAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
    }

    /**
     * Aplica la regla de negocio de puntuación entre 1 y 5.
     */
    private void validateScore(Byte score) {
        if (score == null || score < 1 || score > 5) {
            throw new InvalidDataException("La puntuación debe estar entre 1 y 5.");
        }
    }

    /**
     * Evita que el ID de reserva enviado opcionalmente en el cuerpo contradiga el de la ruta.
     */
    private void validateSubmittedReservationId(Integer reservationId, Integer submittedReservationId) {
        if (submittedReservationId != null && !Objects.equals(reservationId, submittedReservationId)) {
            throw new InvalidDataException("El identificador de la reserva no corresponde a la ruta solicitada.");
        }
    }

    /**
     * Recorta el comentario, convierte texto vacío en null y válida su longitud máxima.
     */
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

    /**
     * Convierte la entidad a DTO y arma el nombre del cliente sin exponer sus datos de contacto.
     */
    private ClientRatingDTO map(ClientRating rating) {
        Consumer client = rating.getClient();
        String clientName = ((client.getFirstname() == null ? "" : client.getFirstname()) + " "
                + (client.getLastname() == null ? "" : client.getLastname())).trim();
        if (clientName.isEmpty() && client.getCredentials() != null) {
            clientName = client.getCredentials().getUsername();
        }

        return new ClientRatingDTO(
                rating.getIdClientRating(),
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
