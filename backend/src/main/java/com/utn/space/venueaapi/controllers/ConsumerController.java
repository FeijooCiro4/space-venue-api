package com.utn.space.venueaapi.controllers;

import com.utn.space.venueaapi.exceptions.InvalidDataException;
import com.utn.space.venueaapi.model.Consumer;
import com.utn.space.venueaapi.model.EDeactivationReason;
import com.utn.space.venueaapi.model.Credential;
import com.utn.space.venueaapi.model.ERoles;
import com.utn.space.venueaapi.model.records.AccountImpactDTO;
import com.utn.space.venueaapi.model.records.ConsumerFilterDTO;

import com.utn.space.venueaapi.service.AccountClosureService;
import com.utn.space.venueaapi.service.ConsumerService;
import com.utn.space.venueaapi.service.EmailVerificationService;
import com.utn.space.venueaapi.service.RegistrationService;
import com.utn.space.venueaapi.service.TokenBlacklistService;
import com.utn.space.venueaapi.model.records.MessageResponseDTO;
import com.utn.space.venueaapi.model.records.RegistroDTO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.AllArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;

@AllArgsConstructor
@RestController
@Tag(name = "Usuarios", description = "Operaciones sobre Consumer.")

@RequestMapping("/api")
public class ConsumerController {

    @Autowired
    private final ConsumerService consumerService;

    @Autowired
    private final RegistrationService registrationService;

    @Autowired
    private final EmailVerificationService emailVerificationService;

    @Autowired
    private final TokenBlacklistService blacklistService;

    @Autowired
    private final AccountClosureService accountClosureService;

    @PostMapping("/usuarios")
    @Operation(
            summary = "Registra un usuario y solicita la verificación de su correo.",
            description = "Registra el perfil completo. La cuenta queda pendiente hasta verificar el email."
    )
    public ResponseEntity<MessageResponseDTO> createUser(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    description = "Datos del usuario, email y contraseña sin codificar",
                    required = true,
                    content = @Content(
                            schema = @Schema(
                                    implementation = RegistroDTO.class),
                            examples = @ExampleObject(
                                    name = "Ejemplo",
                                    value = """
                                    {
                                      "firstname":"Juan",
                                      "lastname":"Pérez",
                                      "email":"juan@example.com",
                                      "phone":"+541112345678",
                                      "username":"Pepe",
                                      "password":"contraseña-de-ejemplo"
                                    }
                                    """)
                    )
            )
            @Valid @RequestBody RegistroDTO dto) {
        Consumer consumer = registrationService.register(dto);
        emailVerificationService.sendVerificationEmail(consumer);

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new MessageResponseDTO("Registro recibido. Revisá tu correo para verificar y activar la cuenta."));
    }

    @GetMapping("/usuarios")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
            summary = "Busca todos los usuarios.",
            description = "Devuelve una lista de todos los usuarios."
    )
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<List<Consumer>> listAllUsers() {
        return ResponseEntity.ok(consumerService.findAll());
    }

    @GetMapping("/usuarios/{id}")
    @PreAuthorize("hasRole('ADMIN') or @securityUtils.isCurrentConsumer(#id, authentication.name)")
    @Operation(
            summary = "Busca un Usuario",
            description = "Busca un usuarios usando su ID."
    )
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<Consumer> listById(@PathVariable Integer id) {
        return ResponseEntity.ok(consumerService.findById(id));
    }

    @PutMapping("/usuarios/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
            summary = "Cambia el estado de un Usuario.",
            description = "Activa (active=true) o desactiva (active=false) la cuenta de un usuario por ID. Un admin no puede desactivar su propia cuenta."
    )
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<MessageResponseDTO> toggleUserStatus(
            @PathVariable Integer id, @RequestParam Boolean active, Principal principal) {
        // Desactivar es la misma baja que DELETE /usuarios/{id}; activar solo vuelve a habilitar la cuenta
        if (Boolean.TRUE.equals(active)) {
            consumerService.reactivate(id);
        } else {
            accountClosureService.deactivateByAdmin(id, principal.getName());
        }
        return ResponseEntity.ok(new MessageResponseDTO(active ? "Usuario activado." : "Usuario desactivado."));
    }

    @GetMapping("/usuarios/{id}/impacto")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
            summary = "Calcula el impacto de dar de baja un usuario o pasarlo a cliente.",
            description = "No cambia nada. Devuelve cuántos espacios quedarían ocultos, cuántas reservas futuras se cancelarían y cuántas de ellas están pagadas. Si la operación se va a rechazar (por ej. una reserva en curso), bloqueado es true y motivoBloqueo dice por qué."
    )
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<AccountImpactDTO> impact(@PathVariable Integer id,
                                                   @RequestParam AccountClosureService.ImpactAction accion,
                                                   Principal principal) {
        return ResponseEntity.ok(accountClosureService.impact(id, accion, principal.getName()));
    }

    @PutMapping("/usuarios/{id}/rol")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
            summary = "Cambia el rol de un Usuario.",
            description = "Asigna ROLE_CLIENT o ROLE_OFFERER a un usuario por ID. Solo los OFFERER (y los ADMIN) pueden publicar espacios. No permite modificar administradores. Al pasar de OFFERER a CLIENT sus espacios quedan ocultos y se cancelan sus reservas futuras (se rechaza si alguna está en curso)."
    )
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<MessageResponseDTO> changeUserRol(@PathVariable Integer id, @RequestParam ERoles rol) {
        accountClosureService.changeRol(id, rol);
        return ResponseEntity.ok(new MessageResponseDTO(rol == ERoles.ROLE_OFFERER
                ? "El usuario ahora puede publicar espacios."
                : "El usuario ya no puede publicar espacios."));
    }

    //Es para para que el admin filtre consumers
    @RequestMapping(value = "/usuarios/byfields", method = {RequestMethod.GET, RequestMethod.POST})
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
            summary = "Lista paginada de Usuarios filtrados por atributos.",
            description = "Los filtros de texto van en el body; active, reason, page, size y sort en la URL. Orden por defecto: los más nuevos primero."
    )
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<Page<Consumer>> findAllByFields(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    description = "Filtros de búsqueda. Los campos en null se ignoran. Nombre, apellido, email y username buscan coincidencias parciales; el teléfono, exacta",
                    required = true,
                    content = @Content(
                            schema = @Schema(
                                    implementation = ConsumerFilterDTO.class),
                            examples = @ExampleObject(
                                    name = "Ejemplo",
                                    value = """
                                    {
                                      "firstname": null,
                                      "lastname": null,
                                      "email": null,
                                      "phone": null,
                                      "username": "pep"}
                                    """)
                    )
            )
            @RequestBody ConsumerFilterDTO consumerFilterDTO,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) EDeactivationReason reason,
            @ParameterObject @PageableDefault(size = 15, sort = "idConsumer", direction = Sort.Direction.DESC) Pageable pageable){
        return ResponseEntity.ok(consumerService.findAllByfields(consumerFilterDTO, active, reason, pageable));
    }

    @DeleteMapping("/usuarios/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
            summary = "Elimina un usuario por ID."
    )
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<MessageResponseDTO> deleteById(@PathVariable Integer id, Principal principal){
        accountClosureService.deactivateByAdmin(id, principal.getName());
        return ResponseEntity.ok(new MessageResponseDTO("Usuario desactivado con exito"));
    }

    @PutMapping("/usuario")
    @PreAuthorize("isAuthenticated()") // Asegura que solo usuarios con sesión activa editen su perfil
    @Operation(
            summary = "Actualiza un Usuario."
    )
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<MessageResponseDTO> updateUser(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    description = "Entra los datos obligatorios de la creacion de una nueva Reserva",
                    required = true,
                    content = @Content(
                            schema = @Schema(
                                    implementation = Credential.class),
                            examples = @ExampleObject(
                                    name = "Ejemplo",
                                    value = """
                                    {
                                      "username":"Pepe",
                                      "isActive": true,
                                      "passwordHash":"fatiga"}
                                    """)
                    )
            )
            @RequestBody ConsumerFilterDTO updateData,
            Principal principal) {
        String username = principal.getName();
        Consumer consumerExistente = consumerService.findByUsername(username);

        if (updateData.firstname() != null) consumerExistente.setFirstname(updateData.firstname());
        if (updateData.lastname() != null) consumerExistente.setLastname(updateData.lastname());

        if (updateData.email() != null && !updateData.email().equals(consumerExistente.getEmail())) {
            if (consumerService.existByEmail(updateData.email())) {
                throw new InvalidDataException("El correo electrónico ya se encuentra registrado por otro usuario.");
            }
            consumerExistente.setEmail(updateData.email());
        }

        if (updateData.phone() != null && !updateData.phone().equals(consumerExistente.getPhone())) {
            if (consumerService.existsByPhone(updateData.phone())) {
                throw new InvalidDataException("El telefono ya se encuentra registrado por otro usuario.");
            }
            consumerExistente.setPhone(updateData.phone());
        }

        consumerService.updateUser(consumerExistente);
        return ResponseEntity.ok(new MessageResponseDTO("Se ha actualizado correctamente tu perfil"));
    }

    @DeleteMapping("/usuario")
    @PreAuthorize("isAuthenticated()")
    @Operation(
            summary = "Elimina un Usuario.",
            description = "Hace un SoftDelete de un usuario."
    )
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<MessageResponseDTO> deleteUser(Principal principal, HttpServletRequest request) {
        String username = principal.getName();
        accountClosureService.deactivateBySelf(username);

        // Invalida el token usado en la baja, igual que en el logout
        String bearerToken = request.getHeader("Authorization");
        if (bearerToken != null && bearerToken.startsWith("Bearer ")) {
            blacklistService.blacklistToken(bearerToken.substring(7));
        }
        return ResponseEntity.ok(new MessageResponseDTO("Tu cuenta ha sido desactivada correctamente."));
    }
}