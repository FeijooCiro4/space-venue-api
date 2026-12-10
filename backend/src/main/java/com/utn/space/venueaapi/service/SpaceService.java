package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.exceptions.IdNotFoundException;
import com.utn.space.venueaapi.exceptions.InvalidDataException;
import com.utn.space.venueaapi.model.*;
import com.utn.space.venueaapi.model.records.LocationBoundingBox;
import com.utn.space.venueaapi.model.records.SpaceDTO;
import com.utn.space.venueaapi.model.records.SpaceFilterDTO;
import com.utn.space.venueaapi.repository.CommentRepository;
import com.utn.space.venueaapi.model.LocationFloorCandidate;
import com.utn.space.venueaapi.repository.SpaceRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

@Service
public class SpaceService {
    private static final double LOCATION_CONFLICT_RADIUS_METERS = 10;
    private static final double EARTH_RADIUS_METERS = 6_371_000;
    private static final int MAX_RESERVATION_HOURS = 23;

    @Autowired
    private EntityManager entityManager;
    @Autowired
    SpaceRepository spaceRepository;
    @Autowired
    ConsumerService consumerService;
    @Autowired
    LocationService locationService;
    @Autowired
    CommentRepository commentRepository;
    @Autowired
    ReservationClosureService reservationClosureService;

    @Value("${app.featured.size:10}")
    private int featuredSize;
    @Value("${app.featured.min-rating:4.4}")
    private double featuredMinRating;
    @Value("${app.featured.default-average-rating:4.0}")
    private double featuredDefaultAverageRating;
    @Value("${app.featured.min-confidence-reviews:3}")
    private int featuredMinConfidenceReviews;
    @Value("${app.featured.max-confidence-reviews:30}")
    private int featuredMaxConfidenceReviews;


    public List<Space> findAll(){
        return spaceRepository.findAll();
    }

    public Page<Space> findAllActives(Pageable pageable){
        return spaceRepository.findAllWithOutInactives(pageable);
    }

    /**
     * Devuelve los espacios destacados ordenados por promedio bayesiano:
     * score = (v / (v + m)) * R + (m / (v + m)) * C, donde R es el rating del espacio,
     * v su cantidad de reseñas, C el promedio global ponderado y m el peso de confianza.
     * m es dinámico (mediana de reseñas acotada entre piso y techo) para adaptarse al
     * volumen real de reseñas de la plataforma sin que espacios con 1 reseña superen a otros muy validados.
     */
    public List<Space> findFeatured() {
        if (featuredSize <= 0) {
            return List.of();
        }
        List<Space> candidates = spaceRepository.findFeaturedCandidates(featuredMinRating);
        if (candidates.isEmpty()) {
            return List.of();
        }

        List<SpaceRatingStats> stats = spaceRepository.findRatingStatsOfBookableWithReviews();
        double globalAverage = calculateGlobalAverage(stats);
        double confidenceWeight = calculateConfidenceWeight(stats);

        Comparator<Space> featuredComparator = Comparator
                .comparingDouble((Space s) -> bayesianScore(s.getRating(), safeCommentCount(s), confidenceWeight, globalAverage))
                .reversed()
                .thenComparing(this::safeCommentCount, Comparator.reverseOrder())
                .thenComparing(Space::getIdSpace, Comparator.nullsLast(Comparator.reverseOrder()));

        return candidates.stream()
                .sorted(featuredComparator)
                .limit(featuredSize)
                .toList();
    }

    private double calculateGlobalAverage(List<SpaceRatingStats> stats) {
        double weightedSum = 0;
        long totalReviews = 0;
        for (SpaceRatingStats stat : stats) {
            Integer count = stat.getCommentCount();
            if (count != null && count > 0) {
                weightedSum += stat.getRating() * count;
                totalReviews += count;
            }
        }
        return totalReviews > 0 ? weightedSum / totalReviews : featuredDefaultAverageRating;
    }

    private double calculateConfidenceWeight(List<SpaceRatingStats> stats) {
        int minConfidence = Math.max(1, featuredMinConfidenceReviews);
        int maxConfidence = Math.max(minConfidence, featuredMaxConfidenceReviews);

        List<Integer> sortedCounts = stats.stream()
                .map(SpaceRatingStats::getCommentCount)
                .filter(count -> count != null && count > 0)
                .sorted()
                .toList();

        if (sortedCounts.isEmpty()) {
            return minConfidence;
        }

        int size = sortedCounts.size();
        double median = (size % 2 == 1)
                ? sortedCounts.get(size / 2)
                : (sortedCounts.get(size / 2 - 1) + sortedCounts.get(size / 2)) / 2.0;

        return Math.max(minConfidence, Math.min(maxConfidence, median));
    }

    private double bayesianScore(double rating, int commentCount, double confidenceWeight, double globalAverage) {
        double denominator = commentCount + confidenceWeight;
        if (denominator <= 0) {
            return globalAverage;
        }
        return (commentCount / denominator) * rating + (confidenceWeight / denominator) * globalAverage;
    }

    private int safeCommentCount(Space space) {
        return space.getCommentCount() != null ? space.getCommentCount() : 0;
    }

    //Panel del admin. active y reason son opcionales: reason filtra por motivo de baja
    public Page<Space> findAllForAdmin(String q, Boolean active, ESpaceDeactivationReason reason, Pageable pageable){
        String texto = (q == null || q.isBlank()) ? null : q.trim();
        return spaceRepository.findAllForAdmin(texto, active, reason, pageable);
    }

    public Boolean existsById(Integer id){
        return spaceRepository.existsBookableById(id);
    }

    public Boolean existsByIdIncludingInactive(Integer id){
        return spaceRepository.existsById(id);
    }

    public Space findById(Integer id){
        return spaceRepository.findById(id).orElseThrow(()-> new IdNotFoundException("el espacio", id));
    }

    public Space findByIdForUpdate(Integer id) {
        Space space = spaceRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new IdNotFoundException("el espacio", id));
        entityManager.refresh(space, LockModeType.PESSIMISTIC_WRITE);
        return space;
    }

    @Transactional
    public void deleteById(Integer id){
        if(!spaceRepository.existsById(id)){
            throw new IdNotFoundException("el espacio", id);
        }
        //Este metodo efectua soft DELETE
        Space space = spaceRepository.findById(id).orElseThrow(() -> new IdNotFoundException("el espacio", id));
        reservationClosureService.closeFutureReservations(space, ECancellationReason.PLATFORM,
                "un administrador dio de baja el espacio.");
        space.setIsActive(false);
        space.setDeactivationReason(ESpaceDeactivationReason.ADMIN);
        spaceRepository.save(space);
    }

    //Permite al admin activar o desactivar un espacio (aprobar o dar de baja)
    @Transactional
    public void setActive(Integer id, Boolean active){
        Space space = findById(id);
        if (Boolean.TRUE.equals(active) && isDeletedByOwner(space)) {
            throw new InvalidDataException("No se puede activar un espacio que fue eliminado por su dueño.");
        }
        if (Boolean.FALSE.equals(active)) {
            reservationClosureService.closeFutureReservations(space, ECancellationReason.PLATFORM,
                    "un administrador dio de baja el espacio.");
        }
        space.setIsActive(active);
        space.setDeactivationReason(Boolean.TRUE.equals(active) ? null : ESpaceDeactivationReason.ADMIN);
        spaceRepository.save(space);
    }

    @Transactional(rollbackFor = Exception.class)
    public void insertSpace(SpaceDTO spaceDTO){
        validateCapacityRange(spaceDTO.minCapacity(), spaceDTO.maxCapacity());
        validateReservationSettings(spaceDTO.minReservationHours(), spaceDTO.maxReservationHours(),
                spaceDTO.openingTime(), spaceDTO.closingTime());
        if(spaceDTO.nameSpace().isBlank()){
            throw new InvalidDataException("Por favor ingrese un nombre para su espacio.");
        }

        if(spaceDTO.description().isBlank()){
            throw new InvalidDataException("Por favor ingrese una descripción para su espacio.");
        }

        if(spaceDTO.basePrice().compareTo(BigDecimal.ZERO) <= 0){
            throw new InvalidDataException("Por favor ingrese un precio válido.");
        }

        Space spaceToInsert = new Space();
        spaceToInsert.setIdSpace(null);
        spaceToInsert.setConsumerOwner(consumerService.findById(spaceDTO.idConsumerOwner()));
        //Si el dueño no puede publicar, el espacio quedaría oculto desde el alta
        if (!spaceToInsert.isOwnerAvailable()) {
            throw new InvalidDataException("El dueño del espacio debe tener la cuenta activa y ser oferente o administrador.");
        }
        validateLocationAndFloor(spaceDTO.location().longitude(), spaceDTO.location().latitude(), spaceDTO.floor(), null);
        spaceToInsert.setLocation(locationService.create(spaceDTO.location().longitude(), spaceDTO.location().latitude()));
        spaceToInsert.setFloor(spaceDTO.floor());
        spaceToInsert.setNameSpace(spaceDTO.nameSpace());
        spaceToInsert.setDescription(spaceDTO.description());
        spaceToInsert.setBasePrice(spaceDTO.basePrice());
        spaceToInsert.setPublicationDate(spaceDTO.publicationDate());
        spaceToInsert.setBufferTime(spaceDTO.bufferTime());
        spaceToInsert.setMinReservationHours(spaceDTO.minReservationHours());
        spaceToInsert.setMaxReservationHours(spaceDTO.maxReservationHours());
        spaceToInsert.setOpeningTime(spaceDTO.openingTime());
        spaceToInsert.setClosingTime(spaceDTO.closingTime());
        spaceToInsert.setMinCapacity(spaceDTO.minCapacity());
        spaceToInsert.setMaxCapacity(spaceDTO.maxCapacity());
        spaceToInsert.setIsActive(true);

        spaceRepository.save(spaceToInsert);
    }


    @Transactional(rollbackFor = Exception.class)
    public void modifySpace(Integer id, SpaceDTO spaceDTO) {
        Space space = findByIdForUpdate(id);
        applyEditableDetails(space, spaceDTO);
    }

    private void applyEditableDetails(Space space, SpaceDTO dto) {
        validateCapacityRange(dto.minCapacity(), dto.maxCapacity());
        validateReservationSettings(dto.minReservationHours(), dto.maxReservationHours(),
                dto.openingTime(), dto.closingTime());
        if (dto.idSpace() != null && !Objects.equals(dto.idSpace(), space.getIdSpace())) {
            throw new InvalidDataException("El ID del cuerpo no coincide con el espacio a modificar.");
        }
        if (dto.idConsumerOwner() != null
                && !Objects.equals(dto.idConsumerOwner(), space.getConsumerOwner().getIdConsumer())) {
            throw new InvalidDataException("No se puede transferir el propietario mediante la edición del espacio.");
        }
        if (dto.nameSpace() == null || dto.nameSpace().isBlank()
                || dto.description() == null || dto.description().isBlank()) {
            throw new InvalidDataException("El nombre y la descripción del espacio son obligatorios.");
        }
        if (dto.basePrice() == null || dto.basePrice().signum() <= 0
                || dto.bufferTime() == null || dto.bufferTime() <= 0) {
            throw new InvalidDataException("El precio y el tiempo entre alquileres deben ser positivos.");
        }
        if (dto.location() == null || dto.location().longitude() == null || dto.location().latitude() == null) {
            throw new InvalidDataException("La ubicación del espacio es obligatoria.");
        }
        validateLocationAndFloor(dto.location().longitude(), dto.location().latitude(), dto.floor(), space.getIdSpace());
        Location location = locationService.create(dto.location().longitude(), dto.location().latitude());
        space.setFloor(dto.floor());
        space.setNameSpace(dto.nameSpace());
        space.setDescription(dto.description());
        space.setBasePrice(dto.basePrice());
        space.setBufferTime(dto.bufferTime());
        space.setMinReservationHours(dto.minReservationHours());
        space.setMaxReservationHours(dto.maxReservationHours());
        space.setOpeningTime(dto.openingTime());
        space.setClosingTime(dto.closingTime());
        space.setMinCapacity(dto.minCapacity());
        space.setMaxCapacity(dto.maxCapacity());
        space.setLocation(location);
        // Conservar propietario, actividad, publicación y catálogo. Los servicios tienen sus propias rutas.
    }

    private void validateReservationSettings(Integer minHours, Integer maxHours,
                                             LocalTime opening, LocalTime closing) {
        if (minHours != null && minHours < 1) {
            throw new InvalidDataException("La duración mínima de reserva debe ser de al menos 1 hora.");
        }
        if (maxHours != null && maxHours < 1) {
            throw new InvalidDataException("La duración máxima de reserva debe ser de al menos 1 hora.");
        }
        if (maxHours != null && maxHours > MAX_RESERVATION_HOURS) {
            throw new InvalidDataException("La duración máxima de reserva no puede superar las "
                    + MAX_RESERVATION_HOURS + " horas.");
        }
        if (minHours != null && maxHours != null && minHours > maxHours) {
            throw new InvalidDataException("La duración mínima no puede ser mayor que la duración máxima.");
        }
        if ((opening == null) != (closing == null)) {
            throw new InvalidDataException("Indique el horario de apertura y de cierre, o ninguno de los dos.");
        }
        if (opening != null && !opening.isBefore(closing)) {
            throw new InvalidDataException("El horario de apertura debe ser anterior al de cierre.");
        }
        if (opening != null && minHours != null
                && Duration.between(opening, closing).toMinutes() < minHours * 60L) {
            throw new InvalidDataException("El horario disponible es más corto que la duración mínima de reserva.");
        }
    }

    private void validateCapacityRange(Integer minCapacity, Integer maxCapacity) {
        if (minCapacity != null && minCapacity < 1) {
            throw new InvalidDataException("La cantidad mínima informada debe ser de al menos 1 persona.");
        }
        if (maxCapacity != null && maxCapacity < 1) {
            throw new InvalidDataException("El aforo máximo informado debe ser de al menos 1 persona.");
        }
        if (minCapacity != null && maxCapacity != null && minCapacity > maxCapacity) {
            throw new InvalidDataException("La cantidad mínima no puede ser mayor que el aforo máximo.");
        }
    }

    private void validateRequestedCapacity(Integer capacity) {
        if (capacity != null && capacity < 1) {
            throw new InvalidDataException("La cantidad de asistentes requerida debe ser de al menos 1 persona.");
        }
    }

    //Se llama antes de agregar, modificar o borrar imágenes o servicios de un espacio.
    //Igual que al editar los datos: si el cambio lo hace el dueño, el espacio vuelve a quedar pendiente de aprobación.
    //Los cambios del admin no lo desactivan (como en modifySpace).
    public void onContentChangedByOwner(Space space) {
        if (!isLoggedUserOwner(space)) return;
        if (isDeletedByOwner(space)) {
            throw new InvalidDataException("No se puede modificar un espacio eliminado.");
        }
        space.setIsActive(false);
        markPendingApproval(space);
        spaceRepository.save(space);
    }

    private boolean isLoggedUserOwner(Space space) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        var owner = space.getConsumerOwner();
        return auth != null && owner != null && owner.getCredentials() != null
                && Objects.equals(owner.getCredentials().getUsername(), auth.getName());
    }

    private void validateLocationAndFloor(BigDecimal longitude, BigDecimal latitude, Integer floor, Integer excludedSpaceId) {
        LocationBoundingBox bounds = calculateBoundingBox(latitude, longitude, LOCATION_CONFLICT_RADIUS_METERS);
        List<LocationFloorCandidate> candidates = spaceRepository.findLocationFloorCandidates(
                bounds.minLatitude(), bounds.maxLatitude(),
                bounds.minLongitude(), bounds.maxLongitude(),
                bounds.crossesAntimeridian(), excludedSpaceId);

        for (LocationFloorCandidate candidate : candidates) {
            double distance = locationService.distanceInMeters(
                    latitude, longitude, candidate.getLatitude(), candidate.getLongitude());
            if (distance <= LOCATION_CONFLICT_RADIUS_METERS
                    && (floor == null || candidate.getFloor() == null || Objects.equals(floor, candidate.getFloor()))) {
                throw new InvalidDataException("Ya existe un espacio cercano sin un piso distinto informado.");
            }
        }
    }

    private LocationBoundingBox calculateBoundingBox(BigDecimal latitude, BigDecimal longitude, double radiusMeters) {
        double centerLatitude = latitude.doubleValue();
        double centerLongitude = longitude.doubleValue();
        double angularRadius = radiusMeters / EARTH_RADIUS_METERS;
        double latitudeDelta = Math.toDegrees(angularRadius);

        BigDecimal minLatitude = BigDecimal.valueOf(Math.max(-90, centerLatitude - latitudeDelta));
        BigDecimal maxLatitude = BigDecimal.valueOf(Math.min(90, centerLatitude + latitudeDelta));

        double cosineLatitude = Math.abs(Math.cos(Math.toRadians(centerLatitude)));
        double longitudeRatio = Math.sin(angularRadius) / cosineLatitude;
        if (cosineLatitude < 1e-12 || longitudeRatio >= 1) {
            return new LocationBoundingBox(minLatitude, maxLatitude,
                    BigDecimal.valueOf(-180), BigDecimal.valueOf(180), false);
        }

        double longitudeDelta = Math.toDegrees(Math.asin(longitudeRatio));
        double rawMinLongitude = centerLongitude - longitudeDelta;
        double rawMaxLongitude = centerLongitude + longitudeDelta;
        boolean crossesAntimeridian = rawMinLongitude < -180 || rawMaxLongitude > 180;
        double minLongitude = crossesAntimeridian ? normalizeLongitude(rawMinLongitude) : rawMinLongitude;
        double maxLongitude = crossesAntimeridian ? normalizeLongitude(rawMaxLongitude) : rawMaxLongitude;

        return new LocationBoundingBox(minLatitude, maxLatitude,
                BigDecimal.valueOf(minLongitude), BigDecimal.valueOf(maxLongitude), crossesAntimeridian);
    }

    private double normalizeLongitude(double longitude) {
        return ((longitude + 180) % 360 + 360) % 360 - 180;
    }

    //Este metodo maneja solo espacios activos
    public Page<Space> findAllByFields(SpaceFilterDTO spaceFilterDTO, Pageable pageable){
        validateRequestedCapacity(spaceFilterDTO.capacity());
        if((spaceFilterDTO.idConsumerOwner() != null) && !consumerService.existsById(spaceFilterDTO.idConsumerOwner())){
            throw new IdNotFoundException("el usuario",spaceFilterDTO.idConsumerOwner());
        }

        if((spaceFilterDTO.idLocation() != null) && !locationService.existsById(spaceFilterDTO.idLocation())){
            throw new IdNotFoundException("la ubicación",spaceFilterDTO.idLocation());
        }

        //La proximidad al usuario se filtra solo si mandó latitud y longitud.
        //Si no encuentra un radio de filtrado en el DTO pongo 5Km de base
        boolean nearby = spaceFilterDTO.lat() != null && spaceFilterDTO.lng() != null;
        BigDecimal maxRadious = spaceFilterDTO.radious() != null ? spaceFilterDTO.radious() : new BigDecimal("5.0");

        return spaceRepository.findAllByFields(
                spaceFilterDTO.idConsumerOwner(),
                spaceFilterDTO.minPrice(),
                spaceFilterDTO.maxPrice(),
                spaceFilterDTO.minRating(),
                spaceFilterDTO.nameSpace(),
                spaceFilterDTO.idLocation(),
                spaceFilterDTO.capacity(),
                nearby,
                nearby ? spaceFilterDTO.lat() : BigDecimal.ZERO,
                nearby ? spaceFilterDTO.lng() : BigDecimal.ZERO,
                maxRadious,
                pageable);
    }


    //Este metodo considera espacios inactivos
    public List<Space> findAllByFieldsWithInactives(SpaceFilterDTO spaceFilterDTO){
        validateRequestedCapacity(spaceFilterDTO.capacity());
        if((spaceFilterDTO.idConsumerOwner() != null) && !consumerService.existsById(spaceFilterDTO.idConsumerOwner())){
            throw new IdNotFoundException("el usuario",spaceFilterDTO.idConsumerOwner());
        }

        if((spaceFilterDTO.idLocation() != null) && !locationService.existsById(spaceFilterDTO.idLocation())){
            throw new IdNotFoundException("la ubicación",spaceFilterDTO.idLocation());
        }

        //Filtro inicial de la base de datos
        List<Space> spaces = spaceRepository.findAllByFieldsWithInactives(
                spaceFilterDTO.idConsumerOwner(),
                spaceFilterDTO.minPrice(),
                spaceFilterDTO.maxPrice(),
                spaceFilterDTO.minRating(),
                spaceFilterDTO.nameSpace(),
                spaceFilterDTO.idLocation(),
                spaceFilterDTO.capacity());//Sigo filtrando por localizacion para poder filtrar por lugares como un shpping.

        //Se hace un filtro por proximidad al usuario, solo si este mando latitud y longitud
        if(spaceFilterDTO.lat() != null && spaceFilterDTO.lng() != null){
            //Si no encuentra un radio de filtrado en el DTO pongo 5Km de base
            BigDecimal maxRadious = spaceFilterDTO.radious() != null ? spaceFilterDTO.radious() : new BigDecimal("5.0");
            //Se usa isSpaceNearBy para filtrar la lista de espacios, primero filtro los espacios que tengan datos de ubicacion incompletos para evitar errores
            spaces = spaces.stream()
                    .filter(space ->space.getLocation()!= null && space.getLocation().getLatitude() != null && space.getLocation().getLongitude() != null)
                    .filter(space -> locationService.isSpaceNearby(spaceFilterDTO.lat(),spaceFilterDTO.lng(),maxRadious,space))
                    .toList();
        }

        return spaces;
    }

    public Page<Space> findAllForOwner(Pageable pageable){
        return spaceRepository.findOwnedNotDeleted(consumerService.getLoggedConsumerId(), pageable);
    }

    public List<Space> findAllByFieldsForOwner(SpaceFilterDTO spaceFilterDTO){
        Integer loggedOwnerId = consumerService.getLoggedConsumerId();
        SpaceFilterDTO auxDTO = new SpaceFilterDTO(
                loggedOwnerId,
                spaceFilterDTO.idLocation(),
                spaceFilterDTO.nameSpace(),
                spaceFilterDTO.minPrice(),
                spaceFilterDTO.maxPrice(),
                spaceFilterDTO.lat(),
                spaceFilterDTO.lng(),
                spaceFilterDTO.radious(),
                spaceFilterDTO.minRating(),
                spaceFilterDTO.capacity()
        );

        return withoutDeletedByOwner(findAllByFieldsWithInactives(auxDTO));
    }

    //Los espacios eliminados por el dueño no se le muestran más en sus listados
    private List<Space> withoutDeletedByOwner(List<Space> spaces) {
        return spaces.stream().filter(space -> !isDeletedByOwner(space)).toList();
    }

    //Si un admin lo había desactivado se conserva ese motivo: editar no convierte la baja del admin en "pendiente de aprobación"
    private void markPendingApproval(Space space) {
        if (space.getDeactivationReason() != ESpaceDeactivationReason.ADMIN) {
            space.setDeactivationReason(ESpaceDeactivationReason.PENDING_APPROVAL);
        }
    }

    private boolean isDeletedByOwner(Space space) {
        // OWNER_PAUSED was historically stored in deletedByOwner as well; keep those records usable.
        return space.getDeactivationReason() != ESpaceDeactivationReason.OWNER_PAUSED
                && (Boolean.TRUE.equals(space.getDeletedByOwner())
                || space.getDeactivationReason() == ESpaceDeactivationReason.OWNER_DELETED);
    }

    //Soft delete hecho por el dueño: queda inactivo y marcado como eliminado para distinguirlo de un espacio pendiente de aprobación
    @Transactional
    public void deleteOwnedSpace(Integer id){
        Integer loggedOwnerId = consumerService.getLoggedConsumerId();
        Space spaceToDelete = findById(id);

        if(!Objects.equals(spaceToDelete.getConsumerOwner().getIdConsumer(), loggedOwnerId)){
            throw new InvalidDataException("Debe ser dueño del espacio que desea eliminar.");
        }
        if (isDeletedByOwner(spaceToDelete)) {
            throw new InvalidDataException("El espacio ya fue eliminado.");
        }
        reservationClosureService.closeFutureReservations(spaceToDelete, ECancellationReason.OWNER,
                "el dueño eliminó el espacio.");
        spaceToDelete.setIsActive(false);
        spaceToDelete.setDeletedByOwner(true);
        spaceToDelete.setDeactivationReason(ESpaceDeactivationReason.OWNER_DELETED);
        spaceRepository.save(spaceToDelete);
    }

    @Transactional
    public void pauseOwnedSpace(Integer id){
        Integer loggedOwnerId = consumerService.getLoggedConsumerId();
        Space spaceToPause = findByIdForUpdate(id);

        if(!Objects.equals(spaceToPause.getConsumerOwner().getIdConsumer(), loggedOwnerId)){
            throw new InvalidDataException("Debe ser dueño del espacio que desea pausar.");
        }
        if (isDeletedByOwner(spaceToPause)) {
            throw new InvalidDataException("El espacio fue eliminado.");
        }
        if (spaceToPause.getDeactivationReason() == ESpaceDeactivationReason.OWNER_PAUSED) {
            throw new InvalidDataException("El espacio ya está pausado.");
        }
        if (!Boolean.TRUE.equals(spaceToPause.getIsActive())) {
            throw new InvalidDataException("Solo se pueden pausar espacios activos.");
        }
        reservationClosureService.closeFutureReservations(spaceToPause, ECancellationReason.OWNER,
                "el dueño pausó el espacio.");
        spaceToPause.setIsActive(false);
        spaceToPause.setDeletedByOwner(false);
        spaceToPause.setDeactivationReason(ESpaceDeactivationReason.OWNER_PAUSED);
        spaceRepository.save(spaceToPause);
    }

    @Transactional
    public void reactiveOwnedSpace(Integer id){
        Integer loggedOwnerId = consumerService.getLoggedConsumerId();
        Space spaceToPause = findByIdForUpdate(id);

        if(!Objects.equals(spaceToPause.getConsumerOwner().getIdConsumer(), loggedOwnerId)){
            throw new InvalidDataException("Debe ser dueño del espacio que desea reactivar.");
        }
        if (isDeletedByOwner(spaceToPause)) {
            throw new InvalidDataException("El espacio fue eliminado.");
        }
        if (spaceToPause.getDeactivationReason() != ESpaceDeactivationReason.OWNER_PAUSED) {
            throw new InvalidDataException("El espacio no está pausado.");
        }
        spaceToPause.setIsActive(true);
        spaceToPause.setDeletedByOwner(false);
        spaceToPause.setDeactivationReason(null);
        spaceRepository.save(spaceToPause);
    }

    @Transactional
    public Space insertOwnedSpace(SpaceDTO spaceDTO) {
        validateCapacityRange(spaceDTO.minCapacity(), spaceDTO.maxCapacity());
        validateReservationSettings(spaceDTO.minReservationHours(), spaceDTO.maxReservationHours(),
                spaceDTO.openingTime(), spaceDTO.closingTime());
        Space space = new Space();

        space.setNameSpace(spaceDTO.nameSpace());
        space.setDescription(spaceDTO.description());
        space.setBasePrice(spaceDTO.basePrice());
        space.setBufferTime(spaceDTO.bufferTime());
        space.setMinReservationHours(spaceDTO.minReservationHours());
        space.setMaxReservationHours(spaceDTO.maxReservationHours());
        space.setOpeningTime(spaceDTO.openingTime());
        space.setClosingTime(spaceDTO.closingTime());
        space.setMinCapacity(spaceDTO.minCapacity());
        space.setMaxCapacity(spaceDTO.maxCapacity());
        space.setIsActive(false); // Los espacios insertados por el dueño pasan a inactivos hasta que el admin los apruebe
        space.setDeactivationReason(ESpaceDeactivationReason.PENDING_APPROVAL);

        space.setPublicationDate(java.time.LocalDate.now());

        if (spaceDTO.location() != null) {
            validateLocationAndFloor(spaceDTO.location().longitude(), spaceDTO.location().latitude(), spaceDTO.floor(), null);
            space.setLocation(locationService.create(spaceDTO.location().longitude(), spaceDTO.location().latitude()));
        } else {
            throw new InvalidDataException("La ubicación geográfica es obligatoria.");
        }
        space.setFloor(spaceDTO.floor());

        if (spaceDTO.services() != null && !spaceDTO.services().isEmpty()) {
            List<SpaceServiceItem> items = spaceDTO.services().stream().map(sDto -> {
                if (sDto.price() == null || sDto.price().signum() < 0) {
                    throw new InvalidDataException("El precio de un servicio no puede ser negativo.");
                }
                if (sDto.description() != null && sDto.description().length() > 255) {
                    throw new InvalidDataException("La descripción del servicio no puede superar los 255 caracteres.");
                }
                if (sDto.maxQuantity() != null && (sDto.maxQuantity() < 1 || sDto.maxQuantity() > 99)) {
                    throw new InvalidDataException("La cantidad máxima de un servicio debe estar entre 1 y 99.");
                }
                SpaceServiceItem item = new SpaceServiceItem();
                item.setDescription(sDto.description());
                item.setPrice(sDto.price());
                item.setMaxQuantity(sDto.maxQuantity() == null ? 1 : sDto.maxQuantity());
                item.setIsActive(true);
                item.setSpace(space);
                return item;
            }).toList();
            space.setServices(items);
        }

        space.setConsumerOwner(consumerService.findById(consumerService.getLoggedConsumerId()));

        return spaceRepository.save(space);
    }

    @Transactional
    public void modifyOwnedSpace(Integer id, SpaceDTO spaceDTO) {
        Integer loggedOwnerId = consumerService.getLoggedConsumerId();
        Space space = findByIdForUpdate(id);
        if (!Objects.equals(space.getConsumerOwner().getIdConsumer(), loggedOwnerId)) {
            throw new AccessDeniedException("Debe ser dueño del espacio que desea modificar.");
        }
        if (isDeletedByOwner(space)) {
            throw new InvalidDataException("No se puede modificar un espacio eliminado.");
        }
        space.setIsActive(false);//Los espacios modificados pasan a inactivos hasta que el admin los apruebe nuevamente
        markPendingApproval(space);
        applyEditableDetails(space, spaceDTO);
    }


    //Convierte el texto recibido a la política; si no existe es un error del usuario, no del servidor
    public void calcularRatingYCount(Space space){
        List<Comment> lista = commentRepository.findAllBySpaceIdSpace(space.getIdSpace());
        if(!lista.isEmpty()){
            space.setCommentCount(lista.size());
            int contador = 0;
            for(Comment comment : lista){
                contador += comment.getScore();
            }
            double promedio = (double) contador / lista.size();
            space.setRating(promedio);
            spaceRepository.updateRatingAndCount(space.getIdSpace(), promedio, lista.size());

        }
        else{
            space.setRating(0);
            space.setCommentCount(0);
            spaceRepository.updateRatingAndCount(space.getIdSpace(), 0, 0);
        }
    }
}
