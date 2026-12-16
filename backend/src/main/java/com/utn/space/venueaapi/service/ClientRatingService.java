package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.exceptions.IdNotFoundException;
import com.utn.space.venueaapi.exceptions.InvalidDataException;
import com.utn.space.venueaapi.model.ClientRating;
import com.utn.space.venueaapi.model.Consumer;
import com.utn.space.venueaapi.model.Reservation;
import com.utn.space.venueaapi.model.ReservationStatus;
import com.utn.space.venueaapi.model.records.ClientRatingDTO;
import com.utn.space.venueaapi.model.records.ClientRatingSummaryDTO;
import com.utn.space.venueaapi.repository.ClientRatingRepository;
import com.utn.space.venueaapi.repository.ReservationRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;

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
     * Registra una calificación para el cliente de una reserva en un estado calificable.
     * El cliente y el oferente se obtienen de la reserva y de la sesión autenticada.
     */
    @Transactional
    public ClientRatingDTO create(Integer reservationId, ClientRatingDTO dto) {
        Reservation reservation = validateReservationForRating(reservationId);
        validateSubmittedReservationId(reservationId, dto.idReservation());
        Integer offererId = consumerService.getLoggedConsumerId();
        Optional<ClientRating> previousRating = clientRatingRepository
                .findByReservation_IdAndIsActiveFalse(reservationId);
        if (clientRatingRepository.findByReservation_IdAndIsActiveTrue(reservationId).isPresent()) {
            throw new InvalidDataException("Ya existe una calificación para esta reserva. Puede consultarla o editarla.");
        }
        if (previousRating.isPresent()
                && !Objects.equals(previousRating.get().getOfferer().getIdConsumer(), offererId)) {
            throw new AccessDeniedException("Solo el oferente autor puede reutilizar esta calificación.");
        }

        validateScore(dto.score());
        if (previousRating.isPresent()) {
            ClientRating rating = previousRating.get();
            rating.setClient(reservation.getConsumer());
            rating.setOfferer(consumerService.findById(offererId));
            rating.setScore(dto.score());
            rating.setPrivateComment(normalizeComment(dto.privateComment()));
            rating.setIsActive(true);
            return map(clientRatingRepository.save(rating));
        }

        ClientRating rating = new ClientRating();
        rating.setReservation(reservation);
        rating.setClient(reservation.getConsumer());
        rating.setOfferer(consumerService.findById(offererId));
        rating.setScore(dto.score());
        rating.setPrivateComment(normalizeComment(dto.privateComment()));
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
        return map(clientRatingRepository.save(rating));
    }

    /**
     * Desactiva la calificación sin eliminar el registro, conservando su historial.
     */
    @Transactional
    public void delete(Integer idClientRating) {
        ClientRating rating = clientRatingRepository.findByIdClientRatingAndIsActiveTrue(idClientRating)
                .orElseThrow(() -> new IdNotFoundException("la calificación privada", idClientRating));
        validateReservationForRating(rating.getReservation().getId());
        validateRatingAccess(rating);
        rating.setIsActive(false);
        clientRatingRepository.save(rating);
    }

    /**
     * Busca la calificación de una reserva y comprueba que quien consulta tenga acceso privado.
     */
    public ClientRatingDTO findByReservation(Integer reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la reserva", reservationId));
        boolean admin = isAdmin();
        ClientRating rating = (admin
                ? clientRatingRepository.findByReservation_Id(reservationId)
                : clientRatingRepository.findByReservation_IdAndIsActiveTrue(reservationId))
                .orElseThrow(() -> new IdNotFoundException("la calificación privada", reservationId));
        validateCanViewClientRatings(reservation);
        return map(rating);
    }

    /**
     * Lista paginada de las calificaciones recibidas por un cliente.
     * El oferente debe tener una reserva con el cliente; el administrador ve las de todos los autores
     * y puede filtrar por estado (active null = activas y dadas de baja).
     */
    public Page<ClientRatingDTO> findForOwner(Integer clientId, Boolean active, Byte score, Pageable pageable) {
        boolean admin = isAdmin();
        if (!admin) {
            validateClientRelationship(clientId);
        }
        Boolean effectiveActive = active;
        if (!admin) {
            effectiveActive = Boolean.TRUE;
        }
        return clientRatingRepository.findPageForClient(
                clientId, null, effectiveActive, score, pageable).map(this::map);
    }

    /**
     * Lista reseñas por autor; el endpoint restringe esta consulta a administradores.
     */
    public Page<ClientRatingDTO> findForOfferer(Integer offererId, Boolean active, Byte score, Pageable pageable) {
        return clientRatingRepository.findPageForOfferer(offererId, active, score, pageable).map(this::map);
    }

    /**
     //Promedio y cantidad de calificaciones activas recibidas por el cliente.
     */
    public ClientRatingSummaryDTO summaryForOwner(Integer clientId) {
        if (!isAdmin()) {
            validateClientRelationship(clientId);
        }
        return new ClientRatingSummaryDTO(
                clientRatingRepository.averageActiveScore(clientId, null),
                clientRatingRepository.countActive(clientId, null)
        );
    }

    /**
     Reactiva una calificación dada de baja (solo administradores, lo controla el endpoint).
     */
    @Transactional
    public void activate(Integer idClientRating) {
        ClientRating rating = clientRatingRepository.findById(idClientRating)
                .orElseThrow(() -> new IdNotFoundException("la calificación privada", idClientRating));
        if (Boolean.TRUE.equals(rating.getIsActive())) {
            throw new InvalidDataException("La calificación ya se encuentra activa.");
        }
        rating.setIsActive(true);
        clientRatingRepository.save(rating);
    }

    /**
     * Exige que la reserva esté en un estado calificable y pertenezca al oferente autenticado.
     */
    private Reservation validateReservationForRating(Integer reservationId) {
        Reservation reservation = reservationRepository.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new IdNotFoundException("la reserva", reservationId));
        if (reservation.getStatus() == null || !Set.of(ReservationStatus.CONFIRMED, ReservationStatus.CANCELLED,
                ReservationStatus.REJECTED, ReservationStatus.COMPLETED).contains(reservation.getStatus())) {
            throw new InvalidDataException(
                    "Solo se pueden calificar reservas en estado CONFIRMED, CANCELLED, REJECTED o COMPLETED.");
        }
        validateOwner(reservation);
        return reservation;
    }

    private void validateCanViewClientRatings(Reservation reservation) {
        if (isAdmin()) {
            return;
        }
        validateClientRelationship(reservation.getConsumer().getIdConsumer());
    }

    private void validateClientRelationship(Integer clientId) {
        Integer offererId = consumerService.getLoggedConsumerId();
        if (!reservationRepository.existsByConsumer_IdConsumerAndSpace_ConsumerOwner_IdConsumer(clientId, offererId)) {
            throw new AccessDeniedException("Solo un oferente con una reserva de este cliente puede consultar sus calificaciones.");
        }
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
     * Convierte la entidad a DTO y expone únicamente los nombres de cliente y autor.
     */
    private ClientRatingDTO map(ClientRating rating) {
        Consumer client = rating.getClient();
        Consumer offerer = rating.getOfferer();
        String clientName = ((client.getFirstname() == null ? "" : client.getFirstname()) + " "
                + (client.getLastname() == null ? "" : client.getLastname())).trim();
        if (clientName.isEmpty() && client.getCredentials() != null) {
            clientName = client.getCredentials().getUsername();
        }
        String offererName = ((offerer.getFirstname() == null ? "" : offerer.getFirstname()) + " "
                + (offerer.getLastname() == null ? "" : offerer.getLastname())).trim();

        return new ClientRatingDTO(
                rating.getIdClientRating(),
                rating.getReservation().getId(),
                client.getIdConsumer(),
                clientName,
                offerer.getIdConsumer(),
                offererName,
                rating.getScore(),
                rating.getPrivateComment(),
                rating.getCreatedAt(),
                rating.getUpdatedAt(),
                rating.getIsActive()
        );
    }
}
