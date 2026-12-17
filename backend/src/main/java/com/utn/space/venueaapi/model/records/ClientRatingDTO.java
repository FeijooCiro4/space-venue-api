package com.utn.space.venueaapi.model.records;

import com.utn.space.venueaapi.model.flags.Create;
import com.utn.space.venueaapi.model.flags.Update;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

@Schema(description = "Calificación privada realizada por un oferente sobre el cliente de una reserva")
public record ClientRatingDTO(
        @Null(groups = Create.class, message = "El identificador no debe enviarse al crear una calificación")
        @NotNull(groups = Update.class, message = "El identificador de la calificación es obligatorio al actualizar")
        @Schema(description = "Identificador de la calificación")
        Integer idClientRating,

        @Positive(groups = {Create.class, Update.class}, message = "El identificador de la reserva debe ser positivo")
        @Schema(description = "Identificador de la reserva")
        Integer idReservation,

        @Positive(groups = {Create.class, Update.class}, message = "El identificador del cliente debe ser positivo")
        @Schema(description = "Identificador del cliente")
        Integer idClient,

        @Schema(description = "Nombre del cliente")
        String clientName,

        @Positive(groups = {Create.class, Update.class}, message = "El identificador del oferente debe ser positivo")
        @Schema(description = "Identificador del oferente")
        Integer idOfferer,

        @Schema(description = "Nombre y apellido del oferente autor")
        String offererName,

        @NotNull(groups = {Create.class, Update.class}, message = "La puntuación es obligatoria")
        @Min(value = 1, groups = {Create.class, Update.class}, message = "La puntuación mínima es 1")
        @Max(value = 5, groups = {Create.class, Update.class}, message = "La puntuación máxima es 5")
        @Schema(description = "Puntuación entre 1 y 5", example = "5")
        Byte score,

        @Size(max = 500, groups = {Create.class, Update.class}, message = "El comentario privado no puede superar los 500 caracteres")
        @Schema(description = "Comentario privado")
        String privateComment,

        @Null(groups = {Create.class, Update.class}, message = "Las fechas las asigna el servidor")
        @Schema(description = "Fecha de creación", accessMode = Schema.AccessMode.READ_ONLY)
        LocalDateTime createdAt,

        @Null(groups = {Create.class, Update.class}, message = "Las fechas las asigna el servidor")
        @Schema(description = "Fecha de última modificación", accessMode = Schema.AccessMode.READ_ONLY)
        LocalDateTime updatedAt,

        @Null(groups = {Create.class, Update.class}, message = "El estado lo asigna el servidor")
        @Schema(description = "Indica si la calificación está activa (false = dada de baja)", accessMode = Schema.AccessMode.READ_ONLY)
        Boolean isActive
) {
}
