package com.utn.space.venueaapi.controllers;

import com.utn.space.venueaapi.model.Notification;
import com.utn.space.venueaapi.model.records.NotificationCreateDTO;
import com.utn.space.venueaapi.model.records.NotificationResponseDTO;
import com.utn.space.venueaapi.service.ConsumerService;
import com.utn.space.venueaapi.service.NotificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import com.utn.space.venueaapi.service.NotificationStreamService;
import jakarta.validation.Valid;

import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.HashMap;
import java.time.ZoneOffset;

@Tag(name = "Notificaciones", description = "Operaciones sobre Notificaciones.")

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {
    @Autowired
    private NotificationService notificationService;
    @Autowired
    private ConsumerService consumerService;
    @Autowired
    private NotificationStreamService notificationStreamService;///SSE

///------------------------------------------------Metodos--------------------------------------------------------------------
    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
            summary = "Crea una notificación",
            description = """
                Crea una notificación para el idConsumer enviado en el body.
                Solo ADMIN puede usarla, para evitar que cualquier usuario mande mensajes arbitrarios a otros.
                """
    )
    @SecurityRequirement(name = "bearerAuth")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(
            description = "Identificador del destinatario y mensaje de la notificación.",
            required = true,
            content = @Content(
                    schema = @Schema(implementation = NotificationCreateDTO.class),
                    examples = @ExampleObject(
                            name = "Nueva notificación",
                            value = """
                                    {
                                      "idConsumer": 15,
                                      "message": "Tu reserva fue confirmada."
                                    }
                                    """
                    )
            )
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "Notificación creada",
                    content = @Content(
                            schema = @Schema(implementation = NotificationResponseDTO.class)
                    )
            ),
            @ApiResponse(responseCode = "400", description = "Datos inválidos"),
            @ApiResponse(responseCode = "403", description = "Se requiere rol ADMIN"),
            @ApiResponse(responseCode = "404", description = "No se encontró el usuario destinatario")
    })
    public ResponseEntity<Map<String, Object>> createNotification(@Valid @RequestBody NotificationCreateDTO request) {
        Notification created = notificationService.createNotification(
                consumerService.findById(request.idConsumer()),
                request.message()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(toDto(created));
    }

    @PostMapping("/offerer-request")
    @PreAuthorize("hasRole('CLIENT')")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "Solicita el rol de oferente",
            description = """
                El usuario logueado (CLIENT) solicita ser oferente. Se envía una notificación a cada
                administrador activo con el username, nombre y email del solicitante. El mensaje lo arma
                el backend. Solo se permite una solicitud cada 24 horas por usuario.
                """
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "Solicitud enviada",
                    content = @Content(schema = @Schema(type = "object", example = "{\"notifiedAdmins\":2}"))
            ),
            @ApiResponse(responseCode = "400", description = "Ya hay una solicitud reciente, el usuario no es cliente o no hay administradores"),
            @ApiResponse(responseCode = "403", description = "Se requiere rol CLIENT")
    })
    public ResponseEntity<Map<String, Integer>> requestOffererRole() {
        int notifiedAdmins = notificationService.requestOffererRole();
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("notifiedAdmins", notifiedAdmins));
    }

    @GetMapping
    @Operation(
            summary = "Busca todas las notificaciones (solo para ADMIN).",
            description = "Devuelve la lista de TODAS las Notificaciones (solo accesible para administradores)."
    )
    @ApiResponse(
            responseCode = "200",
            description = "Lista de notificaciones",
            content = @Content(array = @ArraySchema(
                    schema = @Schema(implementation = NotificationResponseDTO.class)
            ))
    )
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<List<Map<String, Object>>> listAll (){
        List<Map<String, Object>> out = notificationService.listAll().stream().map(this::toDto).toList();
        return ResponseEntity.ok(out);
    }

    @GetMapping("/me")
    @Operation(
            summary = "Lista paginada de notificaciones del usuario autenticado.",
            description = "Devuelve las notificaciones del usuario logueado, las más nuevas primero."
    )
    @PreAuthorize("hasAnyRole('CLIENT', 'OFFERER', 'ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<Page<Map<String, Object>>> getMyNotifications(
            @ParameterObject @PageableDefault(size = 10, sort = {"createdAt", "idNotification"}, direction = Sort.Direction.DESC) Pageable pageable){
        return ResponseEntity.ok(notificationService.listPageForConsumer(pageable).map(this::toDto));
    }

    @GetMapping("/unread-count")
    @Operation(
            summary = "Cuenta las notificaciones no vistas del usuario logueado.",
            description = "Devuelve un objeto JSON con el conteo de notificaciones donde isSeen = false."
    )
    @ApiResponse(
            responseCode = "200",
            description = "Cantidad de notificaciones no vistas",
            content = @Content(
                    schema = @Schema(
                            type = "object",
                            example = "{\"count\":3}"
                    )
            )
    )
    @PreAuthorize("hasAnyRole('CLIENT', 'OFFERER', 'ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<java.util.Map<String, Long>> getUnreadCount() {
        long count = notificationService.countUnseenForConsumer();
        return ResponseEntity.ok(java.util.Map.of("count", count));
    }
    ///-----------------------------------------SSE----------------------------------------------------------------
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(
            summary = "Suscripción SSE a nuevas notificaciones.",
            description = """
                Mantiene una conexión Server-Sent Events para el usuario autenticado.
                Emite el evento "notification" al crear una notificación y "unread-count"
                al marcar notificaciones como vistas.
                """
    )
    @ApiResponse(
            responseCode = "200",
            description = "Conexión SSE",
            content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE)
    )
    @PreAuthorize("hasAnyRole('CLIENT', 'OFFERER', 'ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    public SseEmitter streamNotifications() {
        Integer consumerId = consumerService.getLoggedConsumerId();
        return notificationStreamService.subscribe(consumerId);
    }
    ///---------------------------------------SSE------------------------------------------------------------------
    @GetMapping("/consumer/{id}")
    @Operation(
            summary = "Busca notificaciones de un consumidor",
            description = """
                ADMIN obtiene las notificaciones del id indicado. CLIENT y OFFERER obtienen
                sus propias notificaciones; para esos roles, el id de la ruta se ignora.
                """
    )
    @ApiResponse(
            responseCode = "200",
            description = "Lista de notificaciones",
            content = @Content(array = @ArraySchema(
                    schema = @Schema(implementation = NotificationResponseDTO.class)
            ))
    )
    @PreAuthorize("hasAnyRole('CLIENT', 'OFFERER', 'ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<List<Map<String, Object>>>findAllByIdConsumer(@Parameter(description = "ID del Usuario") @PathVariable Integer id, Authentication authentication){
        List<Notification> list;
        if (authentication.getAuthorities().stream().anyMatch(r -> Objects.equals(r.getAuthority(), "ROLE_ADMIN"))){
            //Logica si es un Admin
            list = notificationService.listAllByIdConsumer(id);
        } else {
            //El cliente solo puede ver sus propias notificaciones
            list = notificationService.listAllByIdConsumerForConsumer();
        }
        return ResponseEntity.ok(list.stream().map(this::toDto).toList());
    }

    @GetMapping("/consumer/onlyunseen")
    @Operation(
            summary = "Busca todas las notificaciones, no vistas, de un Usuario.",
            description = "Devuelve la lista de las Notificaciones con el Atributo (isSeen = false) un Usuario."
    )
    @ApiResponse(
            responseCode = "200",
            description = "Lista de notificaciones",
            content = @Content(array = @ArraySchema(
                    schema = @Schema(implementation = NotificationResponseDTO.class)
            ))
    )
    @PreAuthorize("hasAnyRole('CLIENT', 'OFFERER', 'ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<List<Map<String, Object>>> findAllUnseenByIdconsumer(){
        List<Map<String, Object>> out = notificationService.listAllUnseenForConsumer().stream().map(this::toDto).toList();
        return ResponseEntity.ok(out);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN') or @securityUtils.isNotificationConsumer(#id, authentication.name)")
    @Operation(
            summary = "Busca una notificación en particular.",
            description = "Busca una notificación por su ID."
    )
    @SecurityRequirement(name = "bearerAuth")
    @ApiResponse(
            responseCode = "200",
            description = "Notificación",
            content = @Content(schema = @Schema(implementation = NotificationResponseDTO.class))
    )
    public ResponseEntity<Map<String, Object>> findById(@Parameter(description = "ID de la notificación") @PathVariable Integer id){
        Notification n = notificationService.findById(id);
        return ResponseEntity.status(HttpStatus.OK).body(toDto(n));
    }


    @PostMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN') or @securityUtils.isNotificationConsumer(#id, authentication.name)")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "Marca como vista a una notificación",
            description = "Busca una notificación por su ID y la marca como vista."
    )
    @ApiResponse(
            responseCode = "200",
            description = "Notificación",
            content = @Content(schema = @Schema(implementation = NotificationResponseDTO.class))
    )
    public ResponseEntity<Map<String, Object>> markAsSeen (@Parameter(description = "ID del notificación") @PathVariable Integer id){
        Notification updated = notificationService.markAsSeen(id);
        return ResponseEntity.status(HttpStatus.OK).body(toDto(updated));
    }

    @PatchMapping("/me/read")
    @Operation(
            summary = "Marca como vistas todas las notificaciones del usuario autenticado.",
            description = "Actualiza únicamente las notificaciones no vistas del usuario autenticado."
    )
    @ApiResponse(
            responseCode = "200",
            description = "Cantidad de notificaciones que se marcaron como vistas",
            content = @Content(
                    schema = @Schema(
                            type = "object",
                            example = "{\"updatedCount\":3}"
                    )
            )
    )
    @PreAuthorize("hasAnyRole('CLIENT', 'OFFERER', 'ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<Map<String, Integer>> markAllAsSeenForMe() {
        int updatedCount = notificationService.markAllAsSeenForLoggedConsumer();
        return ResponseEntity.ok(Map.of("updatedCount", updatedCount));
    }

    // --- Helper para serializar Notification con timestamp UTC en milisegundos ---
    private Map<String, Object> toDto(Notification n) {
        Map<String, Object> m = new HashMap<>();
        m.put("idNotification", n.getIdNotification());
        m.put("id", n.getIdNotification());
        m.put("message", n.getMessage());
        m.put("isSeen", n.getIsSeen());
        m.put("seen", n.getIsSeen());
        Long createdMillis = null;
        if (n.getCreatedAt() != null) {
            createdMillis = n.getCreatedAt().atOffset(ZoneOffset.UTC).toInstant().toEpochMilli();
        }
        m.put("createdAt", createdMillis);
        m.put("type", n.getType() != null ? n.getType().name() : null);
        m.put("referenceId", n.getReferenceId());
        m.put("detail", null);
        return m;
    }
}
