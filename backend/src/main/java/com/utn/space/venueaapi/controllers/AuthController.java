package com.utn.space.venueaapi.controllers;

import com.mercadopago.net.HttpStatus;
import com.utn.space.venueaapi.model.Consumer;
import com.utn.space.venueaapi.model.Credential;
import com.utn.space.venueaapi.model.ENotificationType;
import com.utn.space.venueaapi.model.ERoles;
import com.utn.space.venueaapi.model.records.ErrorResponseDTO;
import com.utn.space.venueaapi.model.records.EmailVerificationRequestDTO;
import com.utn.space.venueaapi.model.records.LoginRequestDTO;
import com.utn.space.venueaapi.model.records.LoginResponseDTO;
import com.utn.space.venueaapi.model.records.MessageResponseDTO;
import com.utn.space.venueaapi.security.JwtUtil;
import com.utn.space.venueaapi.security.AuthErrorCode;
import com.utn.space.venueaapi.repository.CredentialRepository;
import com.utn.space.venueaapi.service.ConsumerService;
import com.utn.space.venueaapi.service.EmailVerificationService;
import com.utn.space.venueaapi.service.NotificationService;
import com.utn.space.venueaapi.service.RegistrationService;
import com.utn.space.venueaapi.service.TokenBlacklistService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@Slf4j
@AllArgsConstructor
@RestController
@RequestMapping("/api/auth")
@Tag(name = "Autenticación", description = "Operaciones de autenticación.")
public class AuthController {
    private final AuthenticationManager authenticationManager;
    private final JwtUtil jwtUtil;
    private final RegistrationService registrationService;
    private final ConsumerService consumerService;
    private final CredentialRepository credentialRepository;
    private final PasswordEncoder passwordEncoder;
    private final NotificationService notificationService;
    private final EmailVerificationService emailVerificationService;

    @Autowired
    private TokenBlacklistService blacklistService;

    @PostMapping("/logout")//La respuesta esta en ? porque se pueden devolver 2 DTO distintos
    @Operation(
            summary = "Cierra la sesión",
            description = "Invalida el JWT recibido en Authorization. Si no se envía un Bearer token, responde 400.",
            parameters = @Parameter(
                    name = "Authorization",
                    in = ParameterIn.HEADER,
                    required = false,
                    description = "Token JWT con el formato Bearer <token>",
                    example = "Bearer eyJ..."
            )
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Sesión cerrada",
                    content = @Content(schema = @Schema(implementation = MessageResponseDTO.class))),
            @ApiResponse(responseCode = "400", description = "Token no provisto o inválido",
                    content = @Content(schema = @Schema(implementation = ErrorResponseDTO.class)))
    })
    public ResponseEntity<?> logout(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        if (bearerToken != null && bearerToken.startsWith("Bearer ")) {
            String jwt = bearerToken.substring(7);

            blacklistService.blacklistToken(jwt);

            return ResponseEntity.ok(new MessageResponseDTO("Sesión cerrada exitosamente y token invalidado."));
        }
        return ResponseEntity.badRequest().body(new ErrorResponseDTO(400, "Bad Request", "Token no provisto o inválido."));
    }

    @PostMapping("/login")
    @Operation(
            summary = "Inicia sesión",
            description = "Autentica al usuario y devuelve un JWT, su tipo, rol e identificador de consumidor."
    )
    @io.swagger.v3.oas.annotations.parameters.RequestBody(
            required = true,
            content = @Content(schema = @Schema(implementation = LoginRequestDTO.class))
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Inicio de sesión exitoso",
                    content = @Content(schema = @Schema(implementation = LoginResponseDTO.class))),
            @ApiResponse(responseCode = "401", description = "Credenciales incorrectas, cuenta inactiva o email sin verificar",
                    content = @Content(schema = @Schema(implementation = ErrorResponseDTO.class)))
    })
    public ResponseEntity<?> login(@RequestBody java.util.Map<String, String> loginRequest) {
        String username = loginRequest.get("username");
        String password = loginRequest.get("password");
        try {
            Authentication auth = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(username, password)
            );

            // Se extrae el rol REAL que Spring Security cargó desde la base de datos
            String rol = auth.getAuthorities().stream()
                    .map(org.springframework.security.core.GrantedAuthority::getAuthority)
                    .findFirst()
                    .orElse("ROLE_CLIENT"); // Rol por defecto si el usuario no tuviera ninguno

            // Obtener el consumerId del usuario autenticado
            Consumer consumer = consumerService.findByCredentialsUsername(username);
            Integer consumerId = consumer.getIdConsumer();

            String token = jwtUtil.generarToken(username, rol, consumerId);
            return ResponseEntity.ok(new LoginResponseDTO(token, "Bearer", rol, consumerId));
        } catch (BadCredentialsException e) {
            return loginError(AuthErrorCode.INVALID_CREDENTIALS, "Usuario o contraseña incorrectos.");
        } catch (DisabledException e) {
            Credential credential = credentialRepository.findByUsername(username).orElse(null);
            if (credential == null || !passwordEncoder.matches(password, credential.getPassword())) {
                return loginError(AuthErrorCode.INVALID_CREDENTIALS, "Usuario o contraseña incorrectos.");
            }
            if (Boolean.TRUE.equals(credential.getIsActive())
                    && !Boolean.TRUE.equals(credential.getEmailVerified())) {
                return loginError(AuthErrorCode.EMAIL_NOT_VERIFIED,
                        "Debe verificar su email antes de iniciar sesión.");
            }
            return loginError(AuthErrorCode.ACCOUNT_INACTIVE, "Su cuenta no está activa.");
        }
    }

    private ResponseEntity<ErrorResponseDTO> loginError(AuthErrorCode codigo, String mensaje) {
        return ResponseEntity.status(401).body(new ErrorResponseDTO(
                401, "Unauthorized", mensaje, codigo.name()));
    }

    // Cambio el @RequestBody para que reciba record RegistroDTO
    //Se usa el @valid que faltaba en los registros para que se validen las restricciones de los campos del DTO.
    @PostMapping("/register")
    @Operation(
            summary = "Registra un usuario y su perfil",
            description = "Registra nombre, apellido, email, teléfono, usuario y contraseña. La cuenta se activa al verificar el correo."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Registro recibido; requiere verificar el correo",
                    content = @Content(schema = @Schema(implementation = MessageResponseDTO.class))),
            @ApiResponse(responseCode = "400", description = "Datos inválidos",
                    content = @Content(schema = @Schema(implementation = ErrorResponseDTO.class))),
            @ApiResponse(responseCode = "409", description = "Conflicto con un dato ya registrado",
                    content = @Content(schema = @Schema(implementation = ErrorResponseDTO.class)))
    })
    public ResponseEntity<MessageResponseDTO> register(@Valid @RequestBody com.utn.space.venueaapi.model.records.RegistroDTO dto) {

        Consumer consumer = registrationService.register(dto);
        emailVerificationService.sendVerificationEmail(consumer);
        // La notificación de bienvenida no debe hacer fallar el registro:
        // el usuario ya quedó guardado en la transacción de registrationService.register().
        try {
            notificationService.createNotification(
                    consumer,
                    welcomeMessage(consumer.getCredentials().getRol()),
                    ENotificationType.WELCOME,
                    null
            );
        } catch (Exception e) {
            log.error("No se pudo crear la notificación de bienvenida para '{}'", dto.username(), e);
        }

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new MessageResponseDTO("Registro recibido. Revisá tu correo para verificar y activar la cuenta."));
    }

    private String welcomeMessage(ERoles role) {
        String roleCapabilities = switch (role) {
            case ROLE_CLIENT -> """
                    Con tu rol de cliente podés:
                    - Explorar los espacios publicados, consultar sus detalles y disponibilidad, y usar los filtros de búsqueda.
                    - Solicitar reservas, seguir su estado y gestionar tus reservas desde tu cuenta.
                    - Completar el pago de una reserva y consultar su estado.
                    - Dejar comentarios y calificaciones sobre espacios según las condiciones de la plataforma.
                    - Solicitar el rol de oferente si también querés publicar y administrar espacios.
                    """;
            case ROLE_OFFERER -> """
                    Con tu rol de oferente podés:
                    - Publicar y administrar tus espacios, incluyendo sus imágenes, servicios y disponibilidad.
                    - Consultar las reservas de tus espacios y gestionar su ciclo, por ejemplo confirmarlas, rechazarlas o completarlas.
                    - Conectar tu cuenta de Mercado Pago para habilitar la recepción de pagos por tus reservas.
                    - Usar las funciones de cliente: explorar espacios, reservar y gestionar tus propias reservas.
                    """;
            case ROLE_ADMIN -> """
                    Con tu rol de administrador podés:
                    - Administrar usuarios, cambiar roles y gestionar el estado de sus cuentas.
                    - Revisar y gestionar los espacios publicados en la plataforma.
                    - Consultar y moderar comentarios.
                    - Consultar las reservas y las notificaciones de la plataforma.
                    """;
        };

        return """
                ¡Bienvenido a Space&Venue!

                Gracias por sumarte. Para activar tu cuenta, primero verificá tu dirección de correo electrónico. Una vez activada, vas a poder:

                %s
                Las notificaciones también aparecen en tu cuenta. Si tenés dudas o algo no funciona como esperabas, escribinos.

                ¡Que disfrutes la experiencia!
                El equipo de Space&Venue
                """.formatted(roleCapabilities);
    }

    @PostMapping("/verify-email")
    @Operation(
            summary = "Verifica el correo electrónico y activa la cuenta.",
            description = "Recibe el token en el cuerpo JSON. Vence a las 24 horas y solo puede utilizarse una vez."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Correo verificado"),
            @ApiResponse(responseCode = "400", description = "Token inválido, vencido o ya utilizado")
    })
    public ResponseEntity<MessageResponseDTO> verifyEmail(
            @Valid @RequestBody EmailVerificationRequestDTO request) {
        emailVerificationService.verify(request.token());
        return ResponseEntity.ok(new MessageResponseDTO("Correo verificado. Ya podés iniciar sesión."));
    }

    @PostMapping("/resend-verification")
    @Operation(
            summary = "Solicita el reenvío del enlace de verificación.",
            description = "Recibe el email como parámetro y responde de forma genérica para no revelar si existe una cuenta."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Solicitud procesada"),
            @ApiResponse(responseCode = "429", description = "Se alcanzó el tiempo de espera antes de solicitar otro correo",
                    content = @Content(schema = @Schema(implementation = ErrorResponseDTO.class)))
    })
    public ResponseEntity<MessageResponseDTO> resendVerification(@RequestParam String email) {
        return ResponseEntity.ok(new MessageResponseDTO(emailVerificationService.resend(email)));
    }
}
