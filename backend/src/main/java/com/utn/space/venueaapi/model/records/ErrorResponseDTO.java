package com.utn.space.venueaapi.model.records;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

// Los campos errores y codigo son opcionales para mantener compatibilidad con respuestas existentes.

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponseDTO(int status, String error, String mensaje, Map<String, String> errores, String codigo) {

    public ErrorResponseDTO(int status, String error, String mensaje) {
        this(status, error, mensaje, null, null);
    }

    public ErrorResponseDTO(int status, String error, String mensaje, Map<String, String> errores) {
        this(status, error, mensaje, errores, null);
    }

    public ErrorResponseDTO(int status, String error, String mensaje, String codigo) {
        this(status, error, mensaje, null, codigo);
    }
}
