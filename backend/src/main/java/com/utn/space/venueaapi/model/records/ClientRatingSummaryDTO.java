package com.utn.space.venueaapi.model.records;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Promedio y cantidad de calificaciones activas de un cliente")
public record ClientRatingSummaryDTO(
        @Schema(description = "Promedio de las calificaciones activas (null si no tiene)", example = "4.5")
        Double average,

        @Schema(description = "Cantidad de calificaciones activas", example = "3")
        long total
) {
}
