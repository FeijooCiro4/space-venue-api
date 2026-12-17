package com.utn.space.venueaapi.controllers;

import com.utn.space.venueaapi.model.flags.Create;
import com.utn.space.venueaapi.model.flags.Update;
import com.utn.space.venueaapi.model.records.ClientRatingDTO;
import com.utn.space.venueaapi.model.records.ClientRatingSummaryDTO;
import com.utn.space.venueaapi.model.records.MessageResponseDTO;
import com.utn.space.venueaapi.service.ClientRatingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping("/api/reservations")
@Tag(
        name = "Calificaciones privadas",
        description = """
                Operaciones privadas de calificación de clientes por parte de oferentes.
                Se puede calificar al cliente de una reserva CONFIRMED, CANCELLED, REJECTED o COMPLETED
                perteneciente a un espacio del oferente autenticado, una sola vez por oferente y cliente,
                independientemente de cuántas reservas tengan. La información no es una reseña pública
                ni modifica la puntuación del espacio.
                """
)
public class ClientRatingController {
    private final ClientRatingService clientRatingService;

    public ClientRatingController(ClientRatingService clientRatingService) {
        this.clientRatingService = clientRatingService;
    }


    ///------------------------------------------------------------------------------------------------------------------------/
    @PostMapping("/{idReservation}/client-rating")
    @PreAuthorize("hasRole('OFFERER')")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "Crear una calificación privada del cliente",
            description = """
                    Crea una calificación para el cliente de la reserva indicada. Solo el dueño del espacio
                    puede calificar al cliente de una reserva CONFIRMED, CANCELLED, REJECTED o COMPLETED,
                    una sola vez por cliente, incluso si hay otras reservas o espacios del mismo oferente.
                    Para cambiar la calificación existente debe usar la operación de actualización.
                    El cliente y el
                    oferente se obtienen de la reserva y de la sesión autenticada, no del cuerpo.
                    En el cuerpo solo se utilizan score y privateComment; id debe ser null.
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Calificación creada",
                    content = @Content(schema = @Schema(implementation = ClientRatingDTO.class))),
            @ApiResponse(responseCode = "400", description = "Datos inválidos, puntuación fuera de rango, estado no calificable o ya existe una calificación del oferente para el cliente"),
            @ApiResponse(responseCode = "401", description = "Se requiere autenticación"),
            @ApiResponse(responseCode = "403", description = "El usuario no es oferente o no es dueño del espacio"),
            @ApiResponse(responseCode = "404", description = "No se encontró la reserva"),
            @ApiResponse(responseCode = "409", description = "Ya existe una calificación para el par cliente-oferente")
    })
    public ResponseEntity<ClientRatingDTO> create(
            @Parameter(description = "Identificador de la reserva", example = "42")
            @PathVariable Integer idReservation,
            @RequestBody(
                    description = "Puntuación requerida de 1 a 5 y comentario privado opcional (máximo 500 caracteres).",
                    required = true,
                    content = @Content(
                            schema = @Schema(implementation = ClientRatingDTO.class),
                            examples = @ExampleObject(
                                    name = "Calificación privada",
                                    value = """
                                            {
                                              "id": null,
                                              "idReservation": null,
                                              "idClient": null,
                                              "clientName": null,
                                              "idOfferer": null,
                                              "score": 5,
                                              "privateComment": "Cliente puntual y respetuoso"
                                            }
                                            """
                            )
                    )
            )
            @Validated(Create.class) @org.springframework.web.bind.annotation.RequestBody ClientRatingDTO dto) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(clientRatingService.create(idReservation, dto));
    }


    ///--------------------------------------------------------------------------------------------------------------------
    @PutMapping("/{idReservation}/client-rating")
    @PreAuthorize("hasAnyRole('OFFERER', 'ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "Actualizar una calificación privada",
            description = """
                    Actualiza la puntuación y el comentario privado del cliente de la reserva indicada.
                    El campo id debe contener el identificador de la calificación existente del par
                    cliente-oferente. La ruta identifica una reserva calificable de ese cliente;
                    el cliente y el oferente no se cambian desde el cuerpo.
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Calificación actualizada",
                    content = @Content(schema = @Schema(implementation = ClientRatingDTO.class))),
            @ApiResponse(responseCode = "400", description = "Datos inválidos o el ID no coincide con la calificación de la reserva"),
            @ApiResponse(responseCode = "401", description = "Se requiere autenticación"),
            @ApiResponse(responseCode = "403", description = "El usuario no es dueño del espacio o autor de la calificación"),
            @ApiResponse(responseCode = "404", description = "No se encontró la reserva o su calificación"),
            @ApiResponse(responseCode = "409", description = "Conflicto con un registro existente")
    })
    public ResponseEntity<ClientRatingDTO> update(
            @Parameter(description = "Identificador de la reserva", example = "42")
            @PathVariable Integer idReservation,
            @RequestBody(
                    description = "Envíe el id de la calificación y los nuevos valores de puntuación y comentario.",
                    required = true,
                    content = @Content(
                            schema = @Schema(implementation = ClientRatingDTO.class),
                            examples = @ExampleObject(
                                    name = "Actualizar calificación privada",
                                    value = """
                                            {
                                              "id": 8,
                                              "idReservation": null,
                                              "idClient": null,
                                              "clientName": null,
                                              "idOfferer": null,
                                              "score": 4,
                                              "privateComment": "Cliente colaborador"
                                            }
                                            """
                            )
                    )
            )
            @Validated(Update.class) @org.springframework.web.bind.annotation.RequestBody ClientRatingDTO dto) {
        return ResponseEntity.ok(clientRatingService.update(idReservation, dto));
    }


    ///--------------------------------------------------------------------------------------------------------------------------------------------------------
    @GetMapping("/{idReservation}/client-rating")
    @PreAuthorize("hasAnyRole('OFFERER', 'ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "Consultar la calificación privada del cliente de una reserva",
            description = "Devuelve la calificación del par cliente-oferente correspondiente a la reserva, aunque se haya creado desde otra reserva del mismo cliente y oferente. Un oferente con alguna reserva del cliente en un espacio propio, o un administrador, puede consultar la calificación activa. El administrador también puede ver las inactivas."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Calificación encontrada",
                    content = @Content(schema = @Schema(implementation = ClientRatingDTO.class))),
            @ApiResponse(responseCode = "401", description = "Se requiere autenticación"),
            @ApiResponse(responseCode = "403", description = "El usuario no tiene acceso a la calificación"),
            @ApiResponse(responseCode = "404", description = "No se encontró la reserva o su calificación")
    })
    public ResponseEntity<ClientRatingDTO> findByReservation(
            @Parameter(description = "Identificador de la reserva", example = "42")
            @PathVariable Integer idReservation) {
        return ResponseEntity.ok(clientRatingService.findByReservation(idReservation));
    }


    ///-----------------------------------------------------------------------------------------------------------------------------------------------------------
    @DeleteMapping("/client-rating/{idClientRating}")
    @PreAuthorize("hasAnyRole('OFFERER', 'ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "Eliminar una calificación privada",
            description = "Realiza una baja lógica. Solo el autor oferente o un administrador puede eliminarla."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Calificación desactivada",
                    content = @Content(schema = @Schema(implementation = MessageResponseDTO.class))),
            @ApiResponse(responseCode = "401", description = "Se requiere autenticación"),
            @ApiResponse(responseCode = "403", description = "El usuario no tiene permiso para eliminar la calificación"),
            @ApiResponse(responseCode = "404", description = "No se encontró la reserva o su calificación")
    })
    public ResponseEntity<MessageResponseDTO> delete(
            @Parameter(description = "Identificador de la calificación privada", example = "8")
            @PathVariable Integer idClientRating) {
        clientRatingService.delete(idClientRating);
        return ResponseEntity.ok(new MessageResponseDTO("Calificación privada eliminada."));
    }


    ///----------------------------------------------------------------------------------------------------------------------------------------------------------
    @GetMapping("/{idClient}/ratings")
    @PreAuthorize("hasAnyRole('OFFERER', 'ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "Listar (paginado) las calificaciones privadas de un cliente",
            description = """
                    Devuelve las calificaciones activas recibidas por el cliente. Un oferente debe tener
                    al menos una reserva con ese cliente en un espacio propio; si cumple esa relación,
                    puede consultar reseñas de cualquier autor. Los administradores ven las de todos
                    los oferentes y pueden filtrar por estado con
                    'active' (sin el parámetro: activas y dadas de baja). Se puede filtrar por puntuación
                    y ordenar con sort (por ejemplo sort=score,desc). Por defecto, las más nuevas primero.
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Página de calificaciones privadas"),
            @ApiResponse(responseCode = "401", description = "Se requiere autenticación"),
            @ApiResponse(responseCode = "403", description = "El usuario no tiene el rol requerido o no tiene una reserva con el cliente en un espacio propio")
    })
    public ResponseEntity<Page<ClientRatingDTO>> findForOwner(
            @Parameter(description = "Identificador del cliente cuyas calificaciones se consultan.", example = "42")
            @PathVariable Integer idClient,
            @Parameter(description = "Solo administradores: true = activas, false = dadas de baja, vacío = todas")
            @RequestParam(required = false) Boolean active,
            @Parameter(description = "Filtra por puntuación exacta (1 a 5)", example = "5")
            @RequestParam(required = false) Byte score,
            @ParameterObject @PageableDefault(size = 5, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(clientRatingService.findForOwner(idClient, active, score, pageable));
    }

    @GetMapping("/offerer/{idOfferer}/ratings")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "Listar calificaciones realizadas por un oferente (admin)",
            description = """
                    Devuelve paginadas todas las calificaciones cuyo autor es el oferente indicado,
                    incluidas las inactivas por defecto. Permite filtrar con active y score, ordenar
                    mediante sort (por ejemplo sort=createdAt,desc) y paginar con page y size.
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Página de calificaciones realizadas"),
            @ApiResponse(responseCode = "401", description = "Se requiere autenticación"),
            @ApiResponse(responseCode = "403", description = "Solo un administrador puede consultar este listado")
    })
    public ResponseEntity<Page<ClientRatingDTO>> findByOfferer(
            @Parameter(description = "Identificador del oferente autor.", example = "7")
            @PathVariable Integer idOfferer,
            @Parameter(description = "Filtra por estado: true = activas, false = dadas de baja, vacío = todas")
            @RequestParam(required = false) Boolean active,
            @Parameter(description = "Filtra por puntuación exacta (1 a 5)", example = "5")
            @RequestParam(required = false) Byte score,
            @ParameterObject @PageableDefault(size = 5, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(clientRatingService.findForOfferer(idOfferer, active, score, pageable));
    }


    ///----------------------------------------------------------------------------------------------------------------------------------------------------------
    @GetMapping("/{idClient}/ratings/summary")
    @PreAuthorize("hasAnyRole('OFFERER', 'ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "Promedio y cantidad de calificaciones de un cliente",
            description = "Un oferente debe tener al menos una reserva con el cliente en un espacio propio. El administrador ve todas. Solo cuenta las activas."
    )
    public ResponseEntity<ClientRatingSummaryDTO> summaryForOwner(
            @Parameter(description = "Identificador del cliente", example = "42")
            @PathVariable Integer idClient) {
        return ResponseEntity.ok(clientRatingService.summaryForOwner(idClient));
    }


    ///----------------------------------------------------------------------------------------------------------------------------------------------------------
    @PutMapping("/client-rating/{idClientRating}/activate")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "bearerAuth")
    @Operation(
            summary = "Reactivar una calificación privada",
            description = "Solo administradores. Vuelve a activar una calificación dada de baja."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Calificación reactivada",
                    content = @Content(schema = @Schema(implementation = MessageResponseDTO.class))),
            @ApiResponse(responseCode = "400", description = "La calificación ya estaba activa"),
            @ApiResponse(responseCode = "403", description = "Solo un administrador puede reactivarla"),
            @ApiResponse(responseCode = "404", description = "No se encontró la calificación")
    })
    public ResponseEntity<MessageResponseDTO> activate(
            @Parameter(description = "Identificador de la calificación privada", example = "8")
            @PathVariable Integer idClientRating) {
        clientRatingService.activate(idClientRating);
        return ResponseEntity.ok(new MessageResponseDTO("Calificación privada reactivada."));
    }
}
