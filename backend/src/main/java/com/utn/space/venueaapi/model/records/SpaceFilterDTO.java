package com.utn.space.venueaapi.model.records;

import com.utn.space.venueaapi.model.flags.Update;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

@Schema( description = "Esquema para filtrar Espacios")

public record SpaceFilterDTO(
        Integer idConsumerOwner,
        Integer idLocation,
        String nameSpace,
        Double minPrice,
        Double maxPrice,
        BigDecimal lat, //Latitud del usuario
        BigDecimal lng, //Longitud del usuario
        BigDecimal radious, // Radio de busqueda
        Double minRating, // Calificación promedio mínima
        @Positive(groups = Update.class)
        @Schema(description = "Cantidad de asistentes requerida; devuelve espacios cuyo rango informado la incluye.", example = "80")
        Integer capacity)
{}
