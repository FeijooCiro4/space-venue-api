package com.utn.space.venueaapi.model.records;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record UpdateServiceQuantityDTO(
        @NotNull @Positive @Max(99)
        @Schema(description = "Nueva cantidad contratada", example = "2")
        Integer quantity
) {}
