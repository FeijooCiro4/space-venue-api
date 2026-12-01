package com.utn.space.venueaapi.controllers;

import com.utn.space.venueaapi.service.MercadoPagoConnectionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Tag(name = "Mercado Pago", description = "Conexión de la cuenta de Mercado Pago de los oferentes.")
@RestController
@RequestMapping("/api/mercadopago")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class MercadoPagoController {

    private final MercadoPagoConnectionService connectionService;

    public record OAuthCallbackDTO(String code, String state) {}

    @GetMapping("/oauth/url")
    @PreAuthorize("hasAnyRole('OFFERER', 'ADMIN')")
    @Operation(summary = "URL para conectar la cuenta de Mercado Pago",
            description = "Devuelve {url}: el front redirige ahí. Mercado Pago vuelve a MP_OAUTH_REDIRECT_URI con code y state.")
    public ResponseEntity<Map<String, String>> authorizationUrl(Authentication authentication) {
        return ResponseEntity.ok(Map.of("url", connectionService.authorizationUrl(authentication.getName())));
    }

    @PostMapping("/oauth/callback")
    @PreAuthorize("hasAnyRole('OFFERER', 'ADMIN')")
    @Operation(summary = "Completa la conexión de la cuenta",
            description = "Recibe el code y el state que Mercado Pago agregó a la URL de retorno, y guarda la cuenta conectada.")
    public ResponseEntity<Map<String, Object>> callback(@RequestBody OAuthCallbackDTO body, Authentication authentication) {
        return ResponseEntity.ok(connectionService.connect(authentication.getName(), body.code(), body.state()));
    }

    @GetMapping("/account")
    @Operation(summary = "Estado de la cuenta conectada", description = "Devuelve {connected, mpUserId, connectedAt, expiresAt, liveMode}.")
    public ResponseEntity<Map<String, Object>> status(Authentication authentication) {
        return ResponseEntity.ok(connectionService.status(authentication.getName()));
    }

    @DeleteMapping("/account")
    @PreAuthorize("hasAnyRole('OFFERER', 'ADMIN')")
    @Operation(summary = "Desconecta la cuenta de Mercado Pago",
            description = "Sus espacios dejan de mostrarse y se cancelan las reservas sin pagar. No se permite con reservas pagadas sin terminar.")
    public ResponseEntity<Void> disconnect(Authentication authentication) {
        connectionService.disconnect(authentication.getName());
        return ResponseEntity.noContent().build();
    }
}
