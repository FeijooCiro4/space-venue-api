package com.utn.space.venueaapi.model.records;

import com.utn.space.venueaapi.model.flags.Create;
import com.utn.space.venueaapi.model.flags.CreateAdmin;
import com.utn.space.venueaapi.model.flags.CreateOwned;
import com.utn.space.venueaapi.model.flags.Update;
import com.utn.space.venueaapi.model.flags.UpdateAdmin;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

@Schema(description = "DTO de Espacio")
public record SpaceDTO(
        @Schema(description = "Identificador único", example = "1")
        Integer idSpace,

        @NotNull(groups = CreateAdmin.class)
        @Positive(groups = {CreateAdmin.class, Update.class})
        @Schema(description = "ID del dueño. En edición puede omitirse y no permite transferir el espacio.", example = "22")
        Integer idConsumerOwner,

        @NotNull(groups = {Create.class, Update.class})
        @Valid
        @Schema(description = "Una locación")
        LocationDTO location,

        @Schema(description = "Piso del espacio. Puede ser null; se admiten enteros negativos para subsuelos.", example = "1")
        Integer floor,

        @NotBlank(groups = {Create.class, Update.class})
        @Schema(description = "Nombre del Espacio", example = "Salon de Fiestas: Ejemplo")
        String nameSpace,

        @NotBlank(groups = {Create.class, Update.class})
        @Schema(description = "Descripcion del Espacio")
        String description,

        @NotNull(groups = {Create.class, Update.class})
        @Positive(groups = {Create.class, Update.class})
        @Schema(description = "Precio base del alquiler por hora", example = "25000.00")
        BigDecimal basePrice,

        LocalDate publicationDate,

        @NotNull(groups = {Create.class, Update.class})
        @Positive(groups = {Create.class, Update.class})
        @Schema(description = "Tiempo de receso entre reservas, en minutos", example = "60")
        Integer bufferTime,

        @Positive(groups = {Create.class, Update.class})
        @Schema(description = "Duración mínima de la reserva, en horas", example = "2")
        Integer minReservationHours,

        @Positive(groups = {Create.class, Update.class})
        @Schema(description = "Duración máxima de la reserva, en horas", example = "12")
        Integer maxReservationHours,

        @Schema(description = "Horario diario de apertura para reservas", example = "08:00")
        LocalTime openingTime,

        @Schema(description = "Horario diario de cierre para reservas", example = "20:00")
        LocalTime closingTime,

        @Schema(description = "Actividad. La edición conserva el valor almacenado.")
        Boolean active,

        @Schema(description = "Servicios para creación. Cada servicio acepta maxQuantity opcional (1 = no acumulable). En edición se conserva el catálogo; usar sus rutas específicas.")
        List<ServiceItemDTO> services,

        @Positive(groups = {Create.class, CreateAdmin.class, Update.class, UpdateAdmin.class})
        @Schema(description = "Cantidad mínima informativa de personas admitidas. No modifica el precio ni bloquea reservas.", example = "10")
        Integer minCapacity,

        @Positive(groups = {Create.class, CreateAdmin.class, Update.class, UpdateAdmin.class})
        @Schema(description = "Aforo máximo informativo de personas del espacio. No modifica el precio ni bloquea reservas.", example = "100")
        Integer maxCapacity
) {}
