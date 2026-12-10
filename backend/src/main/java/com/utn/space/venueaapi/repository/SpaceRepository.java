package com.utn.space.venueaapi.repository;

import com.utn.space.venueaapi.model.LocationFloorCandidate;
import com.utn.space.venueaapi.model.ESpaceDeactivationReason;
import com.utn.space.venueaapi.model.Space;
import com.utn.space.venueaapi.model.SpaceRatingStats;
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

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Repository
public interface SpaceRepository extends JpaRepository<Space, Integer> {
    // Misma regla que Space.isBookable(): espacio activo, dueño con cuenta activa, rol OFFERER o ADMIN
    // y cuenta de Mercado Pago conectada
    String BOOKABLE = "s.isActive = true AND s.consumerOwner.credentials.isActive = true " +
            "AND s.consumerOwner.credentials.rol IN (com.utn.space.venueaapi.model.ERoles.ROLE_OFFERER, com.utn.space.venueaapi.model.ERoles.ROLE_ADMIN) " +
            "AND EXISTS (SELECT 1 FROM MercadoPagoAccount mpa WHERE mpa.consumer = s.consumerOwner)";

    // Indica si el usuario tiene espacios que no fueron eliminados por él.
    // Se usa para no quitarle el rol OFFERER a alguien que todavía gestiona espacios
    boolean existsByConsumerOwnerIdConsumerAndDeletedByOwnerFalse(Integer idConsumer);

    // Candidatos dentro de una caja geográfica; la distancia exacta se comprueba en el servicio.
    @Query("""
            SELECT s.floor AS floor,
                   s.location.latitude AS latitude,
                   s.location.longitude AS longitude
            FROM Space s
            WHERE s.location.latitude BETWEEN :minLatitude AND :maxLatitude
              AND (
                    (:crossesAntimeridian = false AND s.location.longitude BETWEEN :minLongitude AND :maxLongitude)
                    OR
                    (:crossesAntimeridian = true AND
                        (s.location.longitude >= :minLongitude OR s.location.longitude <= :maxLongitude))
              )
              AND (:excludedSpaceId IS NULL OR s.idSpace <> :excludedSpaceId)
              AND (s.deletedByOwner = false OR s.deletedByOwner IS NULL)
            """)
    List<LocationFloorCandidate> findLocationFloorCandidates(
            @Param("minLatitude") BigDecimal minLatitude,
            @Param("maxLatitude") BigDecimal maxLatitude,
            @Param("minLongitude") BigDecimal minLongitude,
            @Param("maxLongitude") BigDecimal maxLongitude,
            @Param("crossesAntimeridian") boolean crossesAntimeridian,
            @Param("excludedSpaceId") Integer excludedSpaceId
    );

    // Todos los espacios de un dueño, en cualquier estado
    List<Space> findAllByConsumerOwnerIdConsumer(Integer idConsumer);

    // Bloquear el espacio también funciona cuando aún no tiene ninguna reserva.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Space s WHERE s.idSpace = :id")
    Optional<Space> findByIdForUpdate(@Param("id") Integer id);

    //Este metodo solo busca espacios publicados (activos y con el dueño disponible).
    //La cercanía se calcula con la fórmula de Haversine (radio terrestre de 6371 km, igual que LocationService)
    //para que el filtro quede en la consulta y la paginación sea correcta
    @Query("SELECT s FROM Space s LEFT JOIN s.location l WHERE " +
            "( :nameSpace IS NULL OR LOWER(s.nameSpace) LIKE LOWER(CONCAT('%', :nameSpace, '%')) ) AND " +
            "( :minPrice IS NULL OR s.basePrice >= :minPrice ) AND " +
            "( :maxPrice IS NULL OR s.basePrice <= :maxPrice ) AND " +
            "( :minRating IS NULL OR s.rating >= :minRating ) AND " +
            "( :idConsumerOwner IS NULL OR s.consumerOwner.idConsumer = :idConsumerOwner ) AND " +
            "( :idLocation IS NULL OR l.idLocation = :idLocation ) AND " +
            // Return spaces whose optional min/max range contains the requested number of attendees.
            "( :capacity IS NULL OR (s.maxCapacity IS NOT NULL AND s.maxCapacity >= :capacity " +
            "AND (s.minCapacity IS NULL OR s.minCapacity <= :capacity)) ) AND " +
            "( :nearby = false OR ( l.latitude IS NOT NULL AND l.longitude IS NOT NULL AND " +
            "  6371 * 2 * asin(least(1, sqrt(" +
            "    power(sin(radians(l.latitude - :lat) / 2), 2) + " +
            "    cos(radians(:lat)) * cos(radians(l.latitude)) * power(sin(radians(l.longitude - :lng) / 2), 2)" +
            "  ))) <= :radius ) ) AND " +
            BOOKABLE
    )
    Page<Space> findAllByFields(
            @Param("idConsumerOwner") Integer id_consumer_owner,
            @Param("minPrice") Double minPrice,
            @Param("maxPrice") Double maxPrice,
            @Param("minRating") Double minRating,
            @Param("nameSpace") String name_space, // <- Corregido a String
            @Param("idLocation") Integer id_location,
            @Param("capacity") Integer capacity,
            @Param("nearby") boolean nearby,
            @Param("lat") BigDecimal lat,
            @Param("lng") BigDecimal lng,
            @Param("radius") BigDecimal radius,
            Pageable pageable
    );

    @Query("SELECT s FROM Space s WHERE " +
            "( :nameSpace IS NULL OR LOWER(s.nameSpace) LIKE LOWER(CONCAT('%', :nameSpace, '%')) ) AND " +
            "( :minPrice IS NULL OR s.basePrice >= :minPrice ) AND " +
            "( :maxPrice IS NULL OR s.basePrice <= :maxPrice ) AND " +
            "( :minRating IS NULL OR s.rating >= :minRating ) AND " +
            "( :idConsumerOwner IS NULL OR s.consumerOwner.idConsumer = :idConsumerOwner ) AND " +
            "( :idLocation IS NULL OR s.location.idLocation = :idLocation ) AND " +
            // Return spaces whose optional min/max range contains the requested number of attendees.
            "( :capacity IS NULL OR (s.maxCapacity IS NOT NULL AND s.maxCapacity >= :capacity " +
            "AND (s.minCapacity IS NULL OR s.minCapacity <= :capacity)) )" //Este metodo no filtra los inactivos
    )
    List<Space> findAllByFieldsWithInactives(
            @Param("idConsumerOwner") Integer id_consumer_owner,
            @Param("minPrice") Double minPrice,
            @Param("maxPrice") Double maxPrice,
            @Param("minRating") Double minRating,
            @Param("nameSpace") String name_space,
            @Param("idLocation") Integer id_location,
            @Param("capacity") Integer capacity
    );


    @Query("SELECT s FROM Space s WHERE " + BOOKABLE)
    Page<Space> findAllWithOutInactives(Pageable pageable);

    // "Mis espacios": todos los estados menos los eliminados por el dueño (misma regla que SpaceService.isDeletedByOwner)
    @Query("SELECT s FROM Space s WHERE s.consumerOwner.idConsumer = :idOwner AND " +
            "( s.deactivationReason = com.utn.space.venueaapi.model.ESpaceDeactivationReason.OWNER_PAUSED OR " +
            "  ( COALESCE(s.deletedByOwner, false) = false AND " +
            "    ( s.deactivationReason IS NULL OR s.deactivationReason <> com.utn.space.venueaapi.model.ESpaceDeactivationReason.OWNER_DELETED ) ) )")
    Page<Space> findOwnedNotDeleted(@Param("idOwner") Integer idOwner, Pageable pageable);

    // Panel del admin: todos los espacios. q busca en el nombre del espacio o en el nombre y apellido del dueño
    @Query("SELECT s FROM Space s LEFT JOIN s.consumerOwner o WHERE " +
            "( :q IS NULL OR LOWER(s.nameSpace) LIKE LOWER(CONCAT('%', :q, '%')) " +
            "  OR LOWER(CONCAT(COALESCE(o.firstname, ''), ' ', COALESCE(o.lastname, ''))) LIKE LOWER(CONCAT('%', :q, '%')) ) AND " +
            "( :active IS NULL OR COALESCE(s.isActive, false) = :active ) AND " +
            "( :reason IS NULL OR s.deactivationReason = :reason )")
    Page<Space> findAllForAdmin(@Param("q") String q,
                                @Param("active") Boolean active,
                                @Param("reason") ESpaceDeactivationReason reason,
                                Pageable pageable);


    @Modifying(clearAutomatically = true)
    @Transactional
    @Query("UPDATE Space u SET u.rating = :rating, u.commentCount = :commentCount WHERE u.idSpace = :id")
    void updateRatingAndCount(
            @Param("id") Integer spaceId,
            @Param("rating") double rating,
            @Param("commentCount") Integer commentCount
    );

    @Query("SELECT COUNT(s) > 0 FROM Space s WHERE s.idSpace = :idSpace AND " + BOOKABLE)
    boolean existsBookableById(@Param("idSpace") Integer idSpace);

    // Estadísticas de rating y reseñas de espacios reservables con al menos una reseña para el ranking bayesiano
    @Query("SELECT s.rating AS rating, s.commentCount AS commentCount FROM Space s WHERE s.commentCount > 0 AND " + BOOKABLE)
    List<SpaceRatingStats> findRatingStatsOfBookableWithReviews();

    // Candidatos a espacios destacados; el ordenamiento por puntaje bayesiano se resuelve en SpaceService
    @Query("SELECT s FROM Space s WHERE s.commentCount > 0 AND s.rating > :minRating AND " + BOOKABLE)
    List<Space> findFeaturedCandidates(@Param("minRating") double minRating);
}
