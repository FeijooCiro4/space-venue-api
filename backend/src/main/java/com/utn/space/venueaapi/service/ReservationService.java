package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.config.AppClock;
import com.utn.space.venueaapi.exceptions.*;
import com.utn.space.venueaapi.model.*;
import com.utn.space.venueaapi.model.records.CancellationRefundDTO;
import com.utn.space.venueaapi.model.records.ReservationCalendarDTO;
import com.utn.space.venueaapi.model.records.ReservationDTO;
import com.utn.space.venueaapi.model.records.SelectServiceDTO;
import com.utn.space.venueaapi.repository.SpaceServiceItemRepository;
import com.utn.space.venueaapi.repository.PaymentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import com.utn.space.venueaapi.repository.ReservationRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.HashSet;

@Slf4j
@Service
public class ReservationService {
    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private ConsumerService consumerService;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private SpaceService spaceService;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private CancellationRefundService cancellationRefundService;


    private final SpaceServiceItemRepository spaceServiceItemRepository;

    public ReservationService(SpaceServiceItemRepository spaceServiceItemRepository) {

        this.spaceServiceItemRepository = spaceServiceItemRepository;
    }

    ///--------------------------------------------Metodos------------------------------------------------------------------------------

    public List<Reservation> findAll (){
        return reservationRepository.findAll();
    }

    public Reservation findById (Integer id){
        return reservationRepository.findById(id).orElseThrow(()-> new IdNotFoundException("la reserva",id));
    }

    public List<Reservation> findByIdConsumer(Integer id){
        return reservationRepository.findAllByConsumer_IdConsumer(id);
    }

    public Page<Reservation> findAllForLoggedConsumer(ReservationStatus status, LocalDate date, String text,
                                                      boolean upcomingFirst, Pageable pageable) {
        return findPage(consumerService.getLoggedConsumerId(), null, status, date, text, upcomingFirst, pageable);
    }

    @Transactional(readOnly = true)
    public Page<Reservation> findOwnerReservations(Integer idSpace, ReservationStatus status, String title, LocalDate date,
                                                   Pageable pageable) {
        Integer idOwner = consumerService.getLoggedConsumerId();
        String titleFilter = (title == null) ? "" : title.trim();
        LocalDateTime from = (date == null) ? null : date.atStartOfDay();
        LocalDateTime to   = (date == null) ? null : date.plusDays(1).atStartOfDay();
        return reservationRepository.findOwnerReservations(idOwner, idSpace, status, titleFilter, from, to, pageable);
    }

    public Page<Reservation> findAllBySpaceId(Integer idSpace, ReservationStatus status, LocalDate date, String text,
                                              boolean upcomingFirst, Pageable pageable) {
        return findPage(null, idSpace, status, date, text, upcomingFirst, pageable);
    }

    // text busca en el título, en el nombre del espacio o por número de reserva ("#12" o "12")
    private Page<Reservation> findPage(Integer idConsumer, Integer idSpace, ReservationStatus status, LocalDate date,
                                       String text, boolean upcomingFirst, Pageable pageable) {
        LocalDateTime from = (date == null) ? null : date.atStartOfDay();
        LocalDateTime to   = (date == null) ? null : date.plusDays(1).atStartOfDay();
        String textFilter = (text == null || text.isBlank()) ? null : text.trim().replaceFirst("^#", "");
        if (upcomingFirst) {
            // El orden lo fija la consulta: se descarta el sort que haya llegado
            Pageable unsorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
            return reservationRepository.findPageUpcomingFirst(idConsumer, idSpace, status, from, to, textFilter, AppClock.now(), unsorted);
        }
        return reservationRepository.findPage(idConsumer, idSpace, status, from, to, textFilter, pageable);
    }

    // Estados que ocupan el horario del espacio. Las TENTATIVE se incluyen porque también
    // bloquean nuevas reservas; el front las muestra como "Pendiente".
    private static final List<ReservationStatus> CALENDAR_STATUSES = List.of(
            ReservationStatus.TENTATIVE,
            ReservationStatus.PENDING_PAYMENT,
            ReservationStatus.CONFIRMED,
            ReservationStatus.IN_PROGRESS,
            ReservationStatus.COMPLETED
    );

    // Plazo de pago: lo que llegue primero entre 24 h desde que el dueño acepta y 2 h antes del inicio
    private static final Duration PAYMENT_WINDOW = Duration.ofHours(24);
    private static final Duration PAYMENT_CUTOFF_BEFORE_START = Duration.ofHours(2);
    // Si el plazo que queda es menor a esto, no se puede aceptar la reserva
    private static final Duration MIN_PAYMENT_WINDOW = Duration.ofMinutes(15);
    private static final java.time.format.DateTimeFormatter FECHA_HORA = java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm");

    // Rango máximo que se puede pedir de una vez (una grilla mensual son 42 días).
    private static final long CALENDAR_MAX_DAYS = 62;
    private static final DateTimeFormatter RESERVATION_TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");

    /**
     * Reservas de un espacio entre dos fechas (ambas inclusive), para el calendario.
     * Los datos de cada reserva (id, título, cliente) solo se incluyen si quien consulta
     * es el dueño del espacio, un admin o el propio cliente de esa reserva.
     */
    @Transactional(readOnly = true)
    public List<ReservationCalendarDTO> findCalendarBySpaceId(Integer idSpace, LocalDate from, LocalDate to,
                                                              String username, boolean isAdmin) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new InvalidDateException("El rango de fechas del calendario no es válido.");
        }
        if (ChronoUnit.DAYS.between(from, to) > CALENDAR_MAX_DAYS) {
            throw new InvalidDateException("El rango del calendario no puede superar los " + CALENDAR_MAX_DAYS + " días.");
        }
        Space space = spaceService.findById(idSpace);
        boolean canSeeAll = isAdmin || space.getConsumerOwner().getCredentials().getUsername().equals(username);

        return reservationRepository.findCalendarReservations(
                        idSpace, from.atStartOfDay(), to.plusDays(1).atStartOfDay(), CALENDAR_STATUSES)
                .stream()
                .map(r -> {
                    boolean showDetails = canSeeAll
                            || r.getConsumer().getCredentials().getUsername().equals(username);
                    return new ReservationCalendarDTO(
                            showDetails ? r.getId() : null,
                            r.getFromDate(),
                            r.getUntilDate(),
                            r.getStatus(),
                            showDetails ? r.getTitle() : null,
                            showDetails ? r.getConsumer().getFirstname() + " " + r.getConsumer().getLastname() : null
                    );
                })
                .toList();
    }

    private boolean isSpaceAvailableBetweenDates(LocalDateTime from, LocalDateTime until,
                                                  Space space, Integer excludedReservationId) {
        return reservationRepository.findAllBySpace_IdSpace(space.getIdSpace()).stream()
                .filter(other -> !Objects.equals(other.getId(), excludedReservationId))
                .filter(other -> Boolean.TRUE.equals(other.getIsActive()))
                .filter(other -> other.getStatus() != ReservationStatus.CANCELLED
                        && other.getStatus() != ReservationStatus.REJECTED)
                .noneMatch(other -> !other.getFromDate().isAfter(until.plusMinutes(space.getBufferTime()))
                        && !other.getUntilDate().plusMinutes(space.getBufferTime()).isBefore(from));
    }

    // Usar dentro de una transacción. Refrescar evita reutilizar la entidad leída
    // por @PreAuthorize antes de esperar el bloqueo de otra solicitud.
    public Reservation findByIdForUpdate(Integer id) {
        Reservation reservation = reservationRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new IdNotFoundException("la reserva", id));
        entityManager.refresh(reservation, LockModeType.PESSIMISTIC_WRITE);
        return reservation;
    }

    private void validateBooking(Consumer consumer, Space space, LocalDateTime from,
                                 LocalDateTime until, Integer excludedReservationId) {
        if (from == null || until == null || !until.isAfter(from) || from.isBefore(AppClock.now())) {
            throw new InvalidDateException("La reserva debe comenzar en el futuro y tener una duración positiva.");
        }
        if (Duration.between(from, until).compareTo(Duration.ofHours(24)) >= 0) {
            throw new InvalidDateException("La reserva debe durar menos de 24 horas.");
        }
        if (!space.isBookable()) {
            throw new InvalidReservationException("El espacio no está disponible para reservas.");
        }
        if (space.getConsumerOwner().getIdConsumer().equals(consumer.getIdConsumer())) {
            throw new SelfReservationException("No puede reservar su propio espacio.");
        }
        if (!isSpaceAvailableBetweenDates(from, until, space, excludedReservationId)) {
            throw new InvalidReservationException("La reserva no está disponible en las fechas seleccionadas.");
        }
        long count = reservationRepository.countCompletedReservationsByConsumerAndSpace(
                consumer.getIdConsumer(), space.getIdSpace());
        if (count >= 5) {
            throw new ReservationLimitException("Has alcanzado el límite máximo de 5 reservas en este espacio.");
        }
    }

    private void validateReservationRules(Space space, LocalDateTime from, LocalDateTime until) {
        long minutes = Duration.between(from, until).toMinutes();
        Integer minHours = space.getMinReservationHours();
        Integer maxHours = space.getMaxReservationHours();
        if (minHours != null && minutes < minHours * 60L) {
            throw new InvalidReservationException(
                    "La reserva debe durar al menos " + minHours + " horas en este espacio.");
        }
        if (maxHours != null && minutes > maxHours * 60L) {
            throw new InvalidReservationException(
                    "La reserva no puede durar más de " + maxHours + " horas en este espacio.");
        }

        if (space.getOpeningTime() != null && space.getClosingTime() != null
                && (!from.toLocalDate().equals(until.toLocalDate())
                || from.toLocalTime().isBefore(space.getOpeningTime())
                || until.toLocalTime().isAfter(space.getClosingTime()))) {
            throw new InvalidReservationException("Este espacio solo se puede reservar entre las "
                    + space.getOpeningTime().format(RESERVATION_TIME_FORMATTER) + " y las "
                    + space.getClosingTime().format(RESERVATION_TIME_FORMATTER) + ".");
        }
    }

    private void applyDetails(Reservation reservation, ReservationDTO dto, Space space) {
        List<ServiceSelected> selected = new ArrayList<>();
        BigDecimal extras = BigDecimal.ZERO;
        var ids = new HashSet<Integer>();
        List<SelectServiceDTO> selections = dto.servicesSelected();
        if (selections == null && dto.idServicesSelec() != null) {
            selections = dto.idServicesSelec().stream()
                    .map(id -> new SelectServiceDTO(id, 1))
                    .toList();
        }
        if (selections != null) {
            for (SelectServiceDTO selection : selections) {
                Integer id = selection == null ? null : selection.idService();
                if (id == null || !ids.add(id)) {
                    throw new InvalidReservationException("Los servicios seleccionados deben tener IDs válidos y no repetidos.");
                }
                SpaceServiceItem item = spaceServiceItemRepository.findById(id)
                        .orElseThrow(() -> new IdNotFoundException("el servicio", id));
                if (!item.getSpace().getIdSpace().equals(space.getIdSpace())) {
                    throw new ServiceOutOfPlaceException("El servicio no corresponde al espacio seleccionado.");
                }
                if (!Boolean.TRUE.equals(item.getIsActive())) {
                    throw new InvalidReservationException("El servicio seleccionado no está activo.");
                }
                int quantity = ServiceSelectedService.validateSelection(item, reservation, selection.quantity());
                selected.add(new ServiceSelected(item, reservation, quantity));
                extras = extras.add(item.getPrice().multiply(BigDecimal.valueOf(quantity)));
            }
        }
        reservation.setTitle(dto.title());
        reservation.setDescription(dto.description());
        reservation.setFromDate(dto.fromDate());
        reservation.setUntilDate(dto.untilDate());
        reservation.setSpace(space);
        if (reservation.getServices() == null) reservation.setServices(new ArrayList<>());
        reservation.getServices().clear();
        reservation.getServices().addAll(selected);
        long minutes = java.time.temporal.ChronoUnit.MINUTES.between(dto.fromDate(), dto.untilDate());
        reservation.setFinalPrice(space.getBasePrice().multiply(BigDecimal.valueOf(minutes))
                .divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP).add(extras));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation create(ReservationDTO dto) {
        Space space = spaceService.findByIdForUpdate(dto.idSpace());
        Consumer client = consumerService.findById(consumerService.getLoggedConsumerId());
        validateBooking(client, space, dto.fromDate(), dto.untilDate(), null);
        validateAcceptableStart(dto.fromDate());
        validateReservationRules(space, dto.fromDate(), dto.untilDate());
        // El servidor decide identidad, estado y actividad, incluso si el DTO trae esos campos.
        Reservation reservation = new Reservation();
        reservation.setConsumer(client);
        reservation.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        reservation.setStatus(ReservationStatus.TENTATIVE);
        reservation.setIsActive(true);
        applyDetails(reservation, dto, space);
        Reservation saved = reservationRepository.save(reservation);
        notificationService.createNotification(space.getConsumerOwner(),
                "Nueva reserva de " + client.getFirstname() + " " + client.getLastname()
                        + " para " + space.getNameSpace() + ". Confirmá o rechazá la reserva.",
                ENotificationType.RESERVATION_CREATED,
                saved.getId());
        return saved;
    }

    public void requireEditable(Reservation reservation) {
        requireState(reservation, ReservationStatus.TENTATIVE);
        if (paymentRepository.existsByReservation_Id(reservation.getId())) {
            throw new InvalidReservationException("No se puede editar una reserva que ya tiene un pago registrado.");
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation modify(ReservationDTO dto) {
        Reservation reservation = findByIdForUpdate(dto.id());
        requireEditable(reservation);
        if (!Objects.equals(dto.idConsumer(), reservation.getConsumer().getIdConsumer())) {
            throw new InvalidReservationException("No se puede cambiar el titular de la reserva.");
        }
        Integer oldSpaceId = reservation.getSpace().getIdSpace();
        // Orden estable para dos ediciones que intercambian espacios.
        spaceService.findByIdForUpdate(Math.min(oldSpaceId, dto.idSpace()));
        Space target = spaceService.findByIdForUpdate(Math.max(oldSpaceId, dto.idSpace()));
        if (!target.getIdSpace().equals(dto.idSpace())) target = spaceService.findById(dto.idSpace());
        validateBooking(reservation.getConsumer(), target, dto.fromDate(), dto.untilDate(), reservation.getId());
        validateAcceptableStart(dto.fromDate());
        validateReservationRules(target, dto.fromDate(), dto.untilDate());
        applyDetails(reservation, dto, target);
        return reservationRepository.save(reservation);
    }

    private void requireState(Reservation reservation, ReservationStatus... allowed) {
        if (!Boolean.TRUE.equals(reservation.getIsActive()) ||
                java.util.Arrays.stream(allowed).noneMatch(state -> state == reservation.getStatus())) {
            throw new InvalidReservationException("Operación no permitida para el estado actual de la reserva.");
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation confirmReservation(Integer id) {
        Reservation reservation = findByIdForUpdate(id);
        requireState(reservation, ReservationStatus.TENTATIVE);
        Space space = spaceService.findByIdForUpdate(reservation.getSpace().getIdSpace());
        validateBooking(reservation.getConsumer(), space, reservation.getFromDate(), reservation.getUntilDate(), id);
        LocalDateTime deadline = paymentDeadline(AppClock.now(), reservation.getFromDate());
        // El dueño la acepta; queda confirmada recién cuando el cliente paga (ver PaymentServiceImpl)
        reservation.setStatus(ReservationStatus.PENDING_PAYMENT);
        reservation.setPaymentDeadline(deadline);
        notificationService.createNotification(reservation.getConsumer(),
                "El dueño aceptó tu reserva en " + space.getNameSpace() + ". Tenés hasta el "
                        + deadline.format(FECHA_HORA) + " para pagarla; si no, se cancela.",
                ENotificationType.RESERVATION_CONFIRMED,
                reservation.getId());
        return reservationRepository.save(reservation);
    }


    // Hasta cuándo puede pagar el cliente si el dueño acepta ahora
    static LocalDateTime paymentDeadline(LocalDateTime now, LocalDateTime fromDate) {
        LocalDateTime byWindow = now.plus(PAYMENT_WINDOW);
        LocalDateTime byStart = fromDate.minus(PAYMENT_CUTOFF_BEFORE_START);
        LocalDateTime deadline = byWindow.isBefore(byStart) ? byWindow : byStart;
        if (deadline.isBefore(now.plus(MIN_PAYMENT_WINDOW))) {
            throw new InvalidReservationException("Ya no se puede aceptar esta reserva: el cliente tiene que poder pagarla hasta 2 horas antes del inicio.");
        }
        return deadline.withNano(0);
    }

    // Una reserva que empieza antes de esto ya no se podría aceptar (ver paymentDeadline),
    // así que se rechaza al crearla o editarla en lugar de dejarla TENTATIVE hasta que venza.
    private void validateAcceptableStart(LocalDateTime fromDate) {
        LocalDateTime earliest = AppClock.now().plus(PAYMENT_CUTOFF_BEFORE_START).plus(MIN_PAYMENT_WINDOW);
        if (fromDate.isBefore(earliest)) {
            throw new InvalidReservationException("La reserva tiene que empezar al menos 2 h 15 min después de ahora, "
                    + "para que el dueño pueda aceptarla y haya tiempo de pagarla.");
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation rejectReservation(Integer id) {
        Reservation reservation = findByIdForUpdate(id);
        requireState(reservation, ReservationStatus.TENTATIVE);
        reservation.setStatus(ReservationStatus.REJECTED);
        notificationService.createNotification(reservation.getConsumer(),
                "Tu reserva en " + reservation.getSpace().getNameSpace() + " ha sido rechazada por el propietario.",
                ENotificationType.RESERVATION_REJECTED,
                reservation.getId());
        return reservationRepository.save(reservation);
    }

    // Cancelación pedida por un usuario: el motivo sale de quién la pide.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation cancelReservation(Integer id, String username, boolean isAdmin) {
        Reservation reservation = findByIdForUpdate(id);
        return cancelReservation(reservation, resolveCancellationReason(reservation, username, isAdmin));
    }

    // Cancelación automática (ej. el scheduler con EXPIRED)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation cancelReservation(Integer id, ECancellationReason reason) {
        return cancelReservation(findByIdForUpdate(id), reason);
    }

    // Lo que le correspondería al cliente si quien consulta cancelara la reserva ahora. No modifica nada
    @Transactional(readOnly = true)
    public CancellationRefundDTO previewCancellation(Integer id, String username, boolean isAdmin) {
        Reservation reservation = findById(id);
        requireState(reservation, ReservationStatus.TENTATIVE, ReservationStatus.PENDING_PAYMENT, ReservationStatus.CONFIRMED);
        return cancellationRefundService.preview(reservation, resolveCancellationReason(reservation, username, isAdmin));
    }

    // Si es el cliente de la reserva cuenta como CLIENT aunque también sea admin
    private ECancellationReason resolveCancellationReason(Reservation reservation, String username, boolean isAdmin) {
        if (reservation.getConsumer().getCredentials().getUsername().equals(username)) {
            return ECancellationReason.CLIENT;
        }
        if (reservation.getSpace().getConsumerOwner().getCredentials().getUsername().equals(username)) {
            return ECancellationReason.OWNER;
        }
        if (isAdmin) {
            return ECancellationReason.PLATFORM;
        }
        throw new InvalidReservationException("No podés cancelar esta reserva.");
    }

    private Reservation cancelReservation(Reservation reservation, ECancellationReason reason) {
        requireState(reservation, ReservationStatus.TENTATIVE, ReservationStatus.PENDING_PAYMENT, ReservationStatus.CONFIRMED);
        reservation.setStatus(ReservationStatus.CANCELLED);
        reservation.setCancellationReason(reason);
        // Aplica la política de cancelación y deja guardado el resultado en la reserva
        CancellationRefundDTO refund = cancellationRefundService.applyRefundToReservation(reservation, reason);
        String avisoReintegro = CancellationRefundService.clientNotice(refund);

        Consumer client = reservation.getConsumer();
        Consumer owner = reservation.getSpace().getConsumerOwner();
        String espacio = reservation.getSpace().getNameSpace();
        String cliente = client.getFirstname() + " " + client.getLastname();
        // Se avisa a la parte que no canceló
        switch (reason) {
            case CLIENT -> notificationService.createNotification(owner,
                    "La reserva de " + cliente + " en " + espacio + " fue cancelada por el cliente."
                            + CancellationRefundService.ownerNotice(refund),
                    ENotificationType.RESERVATION_CANCELLED,
                    reservation.getId());
            case OWNER -> notificationService.createNotification(client,
                    "Tu reserva \"" + reservation.getTitle() + "\" en " + espacio + " fue cancelada por el dueño del espacio." + avisoReintegro,
                    ENotificationType.RESERVATION_CANCELLED,
                    reservation.getId());
            case EXPIRED -> {
                notificationService.createNotification(client,
                        "Tu reserva \"" + reservation.getTitle() + "\" en " + espacio + " se canceló porque el dueño no la confirmó a tiempo.",
                        ENotificationType.RESERVATION_CANCELLED,
                        reservation.getId());
                notificationService.createNotification(owner,
                        "La reserva de " + cliente + " en " + espacio + " se canceló porque no la confirmaste antes de la fecha de inicio.",
                        ENotificationType.RESERVATION_CANCELLED,
                        reservation.getId());
            }
            case PAYMENT_EXPIRED -> {
                notificationService.createNotification(client,
                        "Tu reserva \"" + reservation.getTitle() + "\" en " + espacio + " se canceló porque no se pagó a tiempo.",
                        ENotificationType.RESERVATION_CANCELLED,
                        reservation.getId());
                notificationService.createNotification(owner,
                        "La reserva de " + cliente + " en " + espacio + " se canceló porque el cliente no la pagó a tiempo. El horario quedó libre.",
                        ENotificationType.RESERVATION_CANCELLED,
                        reservation.getId());
            }
            default -> {
                notificationService.createNotification(client,
                        "Tu reserva \"" + reservation.getTitle() + "\" en " + espacio + " fue cancelada por un administrador." + avisoReintegro,
                        ENotificationType.RESERVATION_CANCELLED,
                        reservation.getId());
                notificationService.createNotification(owner,
                        "La reserva de " + cliente + " en " + espacio + " fue cancelada por un administrador.",
                        ENotificationType.RESERVATION_CANCELLED,
                        reservation.getId());
            }
        }
        return reservationRepository.save(reservation);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation completeReservation(Integer id) {
        Reservation reservation = findByIdForUpdate(id);
        requireState(reservation, ReservationStatus.CONFIRMED);
        reservation.setStatus(ReservationStatus.COMPLETED);
        return reservationRepository.save(reservation);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation softDelete(Integer id) {
        Reservation reservation = findByIdForUpdate(id);
        reservation.setIsActive(false);
        return reservationRepository.save(reservation);
    }
}
