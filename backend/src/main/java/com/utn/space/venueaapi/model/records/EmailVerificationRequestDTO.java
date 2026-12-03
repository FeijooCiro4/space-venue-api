package com.utn.space.venueaapi.model.records;

import jakarta.validation.constraints.NotBlank;

public record EmailVerificationRequestDTO(
        @NotBlank(message = "El token de verificación es obligatorio")
        String token
) {
}
