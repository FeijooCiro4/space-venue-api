package com.utn.space.venueaapi.model.records;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

@Schema(description = "Calificación privada realizada por un oferente sobre el cliente de una reserva")
public record ClientRatingDTO(
        @Schema(description = "Identificador de la calificación")
        Integer id,
        @Schema(description = "Identificador de la reserva")
        Integer idReservation,
        @Schema(description = "Identificador del cliente")
        Integer idClient,
        @Schema(description = "Nombre del cliente")
        String clientName,
        @Schema(description = "Identificador del oferente")
        Integer idOfferer,
        @NotNull(message = "La puntuación es obligatoria")
        @Min(value = 1, message = "La puntuación mínima es 1")
        @Max(value = 5, message = "La puntuación máxima es 5")
        @Schema(description = "Puntuación entre 1 y 5", example = "5")
        Byte score,
        @Size(max = 500, message = "El comentario privado no puede superar los 500 caracteres")
        @Schema(description = "Comentario privado")
        String privateComment,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
