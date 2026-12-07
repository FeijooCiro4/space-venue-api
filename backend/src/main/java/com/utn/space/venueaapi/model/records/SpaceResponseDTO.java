package com.utn.space.venueaapi.model.records;

import com.utn.space.venueaapi.model.ESpaceDeactivationReason;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;


public record SpaceResponseDTO(
        Integer idSpace, PublicOwner consumerOwner, PublicLocation location, Integer floor,
        String nameSpace, String description,
        BigDecimal basePrice, LocalDate publicationDate, Integer bufferTime,
        Integer minReservationHours, Integer maxReservationHours, LocalTime openingTime, LocalTime closingTime,
        Double rating, Integer commentCount,
        Boolean isActive, Boolean deletedByOwner, ESpaceDeactivationReason deactivationReason,
        // false si el dueño está dado de baja o ya no es oferente: el espacio queda oculto aunque isActive sea true
        Boolean ownerAvailable,
        List<PublicService> services,
        @Schema(description = "Cantidad mínima informativa de personas admitidas.", example = "10")
        Integer minCapacity,
        @Schema(description = "Aforo máximo informativo de personas del espacio; no modifica precios ni limita reservas.", example = "100")
        Integer maxCapacity
) {
    public record PublicOwner(Integer idConsumer, String firstname, String lastname) {}
    public record PublicLocation(Integer idLocation, BigDecimal longitude, BigDecimal latitude) {}
    public record PublicService(Integer id, String description, BigDecimal price, Boolean isActive, Integer maxQuantity) {}
}
