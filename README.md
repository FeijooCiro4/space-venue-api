# Space&Venue - API REST Backend

## 1. Información del sistema

- **Nombre:** Space&Venue (API backend).
- **Tipo:** API REST HTTP stateless desarrollada con Spring Boot.
- **Contexto:** Proyecto académico integrador de la carrera TUP en la UTN FRMDP, desarrollado durante la cursada de 2026.
- **Objetivo:** Conectar propietarios de espacios subutilizados con clientes que necesitan locaciones temporales para eventos de menos de 24 horas.
- **Backend:** aplicación Maven independiente dentro de `backend/`.
- **Base local:** `http://localhost:8080/api`.

## 2. Reglas de negocio

- Cada reserva debe durar estrictamente menos de 24 horas.
- Un cliente no puede reservar un espacio propio.
- Las reservas activas en estado `TENTATIVE`, `PENDING_PAYMENT`, `CONFIRMED`, `IN_PROGRESS` o `COMPLETED` ocupan el calendario. `REJECTED` y `CANCELLED` no bloquean disponibilidad.
- `bufferTime` se expresa en minutos y se aplica antes y después de cada reserva al comprobar solapamientos.
- El precio se calcula en el servidor a partir del precio horario del espacio, la duración y los servicios seleccionados.
- Al contratar un servicio se congelan su descripción y precio en `ServiceSelected`; cambios posteriores del catálogo no alteran el importe contratado.
- Una nueva reserva queda `TENTATIVE`.
- El oferente acepta una reserva y esta pasa a `PENDING_PAYMENT`, con un plazo de pago de hasta 24 horas o hasta dos horas antes del inicio del evento, lo que ocurra primero.
- Al confirmar el pago, la reserva pasa a `CONFIRMED`. Si vence el plazo de pago, pasa a `CANCELLED` con motivo `PAYMENT_EXPIRED`.
- Los demás estados de cancelación son `CLIENT`, `OWNER`, `EXPIRED`, `PLATFORM` y `PAYMENT_REJECTED`, aunque este último se conserva únicamente por compatibilidad histórica.
- Las reservas pagadas pueden registrar porcentaje e importe de reintegro. El reembolso real se solicita a Mercado Pago y se reintenta si falla.
- Los pagos confirmados por webhook o sincronización tienen la misma validez; un retorno exitoso del navegador no confirma por sí solo un pago.

### Política global de cancelación y reembolsos

| Situación | Reembolso |
| --- | --- |
| Sin pago aprobado | No aplica |
| Cancelación del dueño o plataforma | 100% |
| Cancelación del cliente con al menos 7 días de anticipación | 100% |
| Cancelación del cliente con al menos 48 horas de anticipación | 50% |
| Cancelación del cliente con menos de 48 horas | 0% |

Los tiempos se calculan contra `fromDate` en hora argentina mediante `AppClock`. Al cancelar una reserva pagada se guardan `refundPercentage`, `refundAmount` y `refundPending`.

## 3. Arquitectura y convenciones

- Capas: `Controller → Service → Repository → JPA/MySQL`.
- Spring Security mantiene sesiones `STATELESS` y utiliza JWT Bearer firmado con HS256.
- Los DTO desacoplan las entidades JPA del contrato HTTP. Las rutas públicas no exponen credenciales ni datos de contacto privados.
- Las validaciones usan Jakarta Validation y excepciones de dominio normalizadas por `GlobalExceptionHandler`.
- Spring Security produce respuestas JSON normalizadas para errores 401 y 403.
- `@EnableMethodSecurity`, `@PreAuthorize` y verificaciones de titularidad protegen las operaciones sensibles.
- Las contraseñas se almacenan con BCrypt.
- El esquema se administra con `spring.jpa.hibernate.ddl-auto=update`; no es un sistema de migraciones versionado.
- Las operaciones sensibles bloquean entidades o reservas para evitar conflictos concurrentes.
- `spring.jpa.open-in-view=false` está habilitado para evitar conexiones JDBC retenidas por el stream SSE de notificaciones.
- Las fechas de negocio se procesan con una configuración compartida de reloj en hora argentina.

## 4. Roles y permisos

Los nombres persistidos son `ROLE_CLIENT`, `ROLE_OFFERER` y `ROLE_ADMIN`.

| Actor | Permisos principales |
| --- | --- |
| Público | Explorar espacios publicados y destacados, consultar detalles e imágenes, buscar y leer reseñas públicas, registrarse, verificar el correo e iniciar sesión. |
| Cliente | Gestionar perfil y reservas propias, seleccionar servicios, pagar reservas aceptadas, cancelar reservas y comentar espacios elegibles. |
| Oferente | Crear y mantener espacios propios, imágenes y servicios; recibir reservas; aceptar, rechazar, completar o cancelar reservas; administrar la cuenta Mercado Pago; calificar clientes de forma privada. |
| Administrador | Gestionar usuarios y roles, aprobar o desactivar cuentas y espacios, moderar comentarios y calificaciones, y consultar datos administrativos. |

El registro público crea únicamente `ROLE_CLIENT`. El cambio a oferente requiere una solicitud y aprobación administrativa. La solicitud tiene una limitación de 24 horas.

## 5. Funcionalidades implementadas

### Registro, seguridad y cuentas

- Registro con perfil completo o registro administrativo mínimo.
- Activación mediante enlace enviado por correo electrónico.
- Verificación y reenvío de enlace de verificación.
- Login JWT con vigencia de 10 horas.
- Logout con revocación persistente en `revoked_tokens`.
- Edición y baja lógica del perfil propio.
- Cambio de estado y rol por administradores.
- Evaluación del impacto de una baja de cuenta.
- Solicitud para pasar a oferente.

### Espacios e imágenes

- Catálogo público, detalle, filtros y listado paginado.
- Espacios destacados mediante ranking bayesiano.
- Alta de espacios por administradores y por propietarios.
- Aproximación a moderación: los espacios creados o editados por un propietario quedan `PENDING_APPROVAL`.
- Pausa y reactivación por parte del propietario.
- Baja lógica administrativa o del propietario.
- Motivos de desactivación: `OWNER_DELETED`, `OWNER_PAUSED`, `ADMIN` y `PENDING_APPROVAL`.
- Duración mínima y máxima configurable en horas.
- Horario diario opcional de apertura y cierre.
- Servicios opcionales asociados a un espacio.
- URLs prefirmadas de S3 y almacenamiento público mediante CloudFront.

### Espacios destacados

`GET /api/spaces/featured` devuelve hasta `app.featured.size` espacios reservables con al menos una reseña y rating mayor a `app.featured.min-rating`.

El orden usa:

```text
score = (v / (v + m)) * R + (m / (v + m)) * C
```

- `R`: rating del espacio.
- `v`: cantidad de reseñas del espacio.
- `C`: promedio global ponderado por reseñas.
- `m`: mediana dinámica de reseñas limitada entre `min-confidence-reviews` y `max-confidence-reviews`.

Valores actuales por defecto:

| Propiedad | Valor |
| --- | --- |
| `app.featured.size` | `10` |
| `app.featured.min-rating` | `4.4` |
| `app.featured.default-average-rating` | `4.0` |
| `app.featured.min-confidence-reviews` | `3` |
| `app.featured.max-confidence-reviews` | `30` |

### Reservas y calendario

- Creación, edición y consulta de reservas.
- Cálculo del precio y validación de duración, horario, buffer y disponibilidad.
- Control de autorreserva y límite de cinco reservas confirmadas/completadas por cliente y espacio.
- Confirmación, rechazo, cancelación, inicio y finalización.
- Calendario con rango máximo de 62 días.
- Vista previa del reintegro antes de cancelar.
- Sincronización manual de pagos.
- Checkout Mercado Pago para reservas `PENDING_PAYMENT`.
- Servicios adicionales modificables mientras la reserva está activa y `TENTATIVE`, sin pagos registrados.

### Pagos Mercado Pago

- Checkout mediante preferencia y cuenta Mercado Pago del oferente.
- Sincronización de estado de la reserva.
- Webhook de notificaciones firmado.
- Reembolsos parciales o totales desde la cuenta del oferente.
- Reintentos periódicos de reembolsos pendientes.
- Conexión OAuth del oferente.
- Renovación de tokens próximos a vencer.
- Comisión de marketplace configurable.
- Desconexión bloqueada si existen reservas pagadas sin finalizar o reembolsos pendientes.

### Comentarios y calificaciones

- Comentarios públicos asociados a espacios y consumidores.
- Creación, edición, desactivación y moderación de comentarios.
- Filtros por espacio, usuario, puntuación y estado.
- Consultas de elegibilidad y estado del comentario.
- Calificaciones privadas de clientes realizadas por oferentes.
- Cálculo privado de promedio y cantidad de calificaciones de un cliente.
- Reactivación administrativa de calificaciones.
- Las calificaciones privadas no modifican `Space.rating` ni `Space.commentCount`.

### Notificaciones

- Notificaciones persistidas por usuario.
- Contador de no leídas.
- Consulta individual, masiva y filtrada.
- Marcado individual y masivo como leído.
- Solicitud de cambio a rol oferente.
- Stream SSE en `/api/notifications/stream`.
- Heartbeats periódicos de SSE.

### Tareas programadas

- Estados de reservas: cada 10 segundos.
- Ratings y conteos de comentarios de espacios: cada 60 segundos.
- Limpieza de JWT revocados: cada hora.
- Reintentos de reembolsos: cada 10 minutos.
- Renovación de credenciales Mercado Pago: una vez por día.
- Heartbeats SSE: cada 25 segundos.

## 6. Modelo de datos JPA

Las entidades están bajo `backend/src/main/java/com/utn/space/venueaapi/model/`. Los nombres físicos pueden diferir de los nombres Java.

| Entidad | Datos principales |
| --- | --- |
| `Consumer` / `consumers` | Perfil, nombre, apellido, email y teléfono. |
| `Credential` / `credentials` | Username, contraseña BCrypt, rol, estado y motivo de desactivación. |
| `VerificationToken` / `verification_tokens` | Token de verificación de correo, vencimiento y uso. |
| `Space` / `spaces` | Nombre, descripción, precio, ubicación, buffer, duración mínima/máxima, horario, rating, contador y estado. |
| `Location` / `locations` | Latitud y longitud. |
| `SpaceImage` / `spaceimages` | Nombre, URL y asociación a un espacio. |
| `SpaceServiceItem` / `services` | Servicio ofrecido por un espacio, precio y estado. |
| `Reservation` / `reservations` | Fechas, precio, estado, servicios, cliente, espacio, plazo de pago y datos de reintegro. |
| `ServiceSelected` / `servicesselected` | Servicio contratado, cantidad, descripción congelada y `priceAtReservation`. |
| `Comment` / `comments` | Comentario público, puntuación, estado y motivo de desactivación. |
| `ClientRating` / `client_ratings` | Calificación privada de 1 a 5 hecha por un oferente sobre un cliente. |
| `Notification` / `notifications` | Mensaje, fecha, tipo y estado de lectura. |
| `MercadoPagoAccount` / `mercadopago_accounts` | Credenciales cifradas y estado de la cuenta OAuth del oferente. |
| `PaymentModel` / `payments` | Pago externo, estado, importe y referencia Mercado Pago. |
| `PaymentRefund` / `payment_refunds` | Reembolso solicitado, importe y estado de pendiente. |
| `RevokedToken` / `revoked_tokens` | Huella SHA-256 del JWT revocado y fecha de vencimiento. |

Las claves exactas y nombres físicos se definen en las anotaciones JPA. No hay un DDL versionado ni una carpeta de migraciones vigente en el repositorio. Hibernate crea o modifica el esquema al arrancar.

## 7. Catálogo principal de endpoints

Todas las rutas siguientes están bajo `/api`, salvo Swagger y OpenAPI.

| Módulo | Métodos y rutas principales | Permiso |
| --- | --- | --- |
| Autenticación | `POST /auth/register`, `/auth/login`, `/auth/logout` | Público, público y autenticado respectivamente |
| Verificación | `POST /auth/verify-email`, `/auth/resend-verification` | Público |
| Espacios públicos | `GET /spaces`, `/spaces/{id}`, `/spaces/featured`; `POST /spaces/byfields` | Público |
| Espacios propios | `GET /spaces/ownedspaces`; `POST /spaces/ownedspace`; `PUT /spaces/ownedspace/{id}` | Oferente o administrador |
| Pausa/reactivación | `DELETE /spaces/ownedspace/pause/{id}`; `PUT /spaces/ownedspace/reactive/{id}` | Propietario oferente |
| Espacios administrativos | `GET /spaces/showinactives`; `PUT /spaces/{id}/active`; `POST /spaces`; `PUT /spaces/{id}`; `DELETE /spaces/{id}` | Administrador |
| Imágenes | `GET /spaceimages/**`; `POST /spaceimages/upload-url`; `POST /spaceimages`; `PUT /spaceimages/{id}`; `DELETE /spaceimages/{id}` | Lectura pública; escritura para propietario o administrador |
| Servicios | `GET /services/space/{idSpace}`; `POST /services/insert`; `PUT /services/update/{id}`; `DELETE /services/space/{idSpace}/delete/{id}` | Lectura autenticada; modificación para propietario o administrador |
| Servicios contratados | `GET /servicesselected/reservation/{idReservation}`; `POST /servicesselected/insert/list/{idReservation}`; `DELETE /servicesselected/delete/{id}`; `PATCH /servicesselected/{id}/quantity` | Titular o administrador |
| Reservas | `POST /reservations`; `PUT /reservations`; `GET /reservations/me`, `/reservations`, `/reservations/{id}`, `/reservations/owner` | Según rol y titularidad |
| Reservas por espacio | `GET /reservations/space/{idSpace}`, `/reservations/space/{idSpace}/calendar` | Propietario o administrador; datos limitados según acceso |
| Transiciones | `PUT /reservations/confirm/{id}`, `/reject/{id}`, `/complete/{id}`, `/cancel/{id}` | Propietario/cliente según operación |
| Cancelación | `GET /reservations/{id}/cancellation-preview`; `DELETE /reservations/{id}` | Titular/propietario o administrador |
| Pago | `POST /reservations/{id}/checkout`, `/reservations/{id}/payment-sync` | Cliente titular |
| Mercado Pago | `GET /mercadopago/oauth/url`, `/mercadopago/account`; `POST /mercadopago/oauth/callback`; `DELETE /mercadopago/account` | Oferente o administrador |
| Webhook | `POST /v1/payments/webhook` | Mercado Pago; validación de firma |
| Comentarios | `GET /comments/**`; `POST /comments`; `PUT /comments/{id}`; `DELETE /comments/{id}` y operaciones de moderación | Público para lecturas públicas; autenticado o administrador según operación |
| Calificación privada | `POST /reservations/{idReservation}/client-rating`; `PUT /reservations/{idReservation}/client-rating`; `GET /reservations/{idReservation}/client-rating`; `GET /reservations/{idClient}/ratings`; `GET /reservations/{idClient}/ratings/summary`; `DELETE /reservations/client-rating/{idClientRating}`; `PUT /reservations/client-rating/{idClientRating}/activate` | Oferente o administrador; una calificación por par cliente-oferente, compartida entre sus reservas |
| Usuarios | `GET /usuarios`, `/usuarios/{id}`, `/usuarios/byfields`; `PUT /usuarios/{id}/status`, `/usuarios/{id}/rol`, `/usuario`; `GET /usuarios/{id}/impacto`; `DELETE /usuarios/{id}`, `/usuario` | Administrador o perfil propio según operación |
| Notificaciones | `GET /notifications/me`, `/notifications/unread-count`, `/notifications/stream`, `/notifications/{id}`; `PATCH /notifications/me/read`; `POST /notifications/offerer-request` | Autenticado |

Swagger es la referencia completa de parámetros y cuerpos:

- Local: [Swagger UI](http://localhost:8080/swagger-ui/index.html)
- OpenAPI: [JSON](http://localhost:8080/v3/api-docs)

Enviar el JWT como:

```http
Authorization: Bearer <JWT>
```

El login devuelve el JWT como texto plano. La paginación usa parámetros Spring `page`, `size` y `sort`; el tamaño máximo configurado es 50 elementos por página.

## 8. Tecnologías

| Tecnología | Versión o detalle |
| --- | --- |
| Java | 17 |
| Spring Boot | 4.0.6 |
| Spring Web MVC, Security, Validation y Data JPA | Starters de Spring Boot |
| Hibernate/JPA | `ddl-auto=update` |
| MySQL | Compatible con el conector `mysql-connector-j`; el proyecto no fija una versión mínima del servidor |
| SpringDoc OpenAPI | `springdoc-openapi-starter-webmvc-ui` 3.0.2 |
| JJWT | 0.12.5, firma HS256 |
| MapStruct | 1.7.0.Beta1 |
| Mercado Pago SDK | 3.2.0 |
| AWS SDK S3 | 2.56.0 |
| Maven | Wrapper incluido |
| Pruebas | H2 y starters de test de Spring Boot |

## 9. Variables de entorno

El backend no carga automáticamente archivos `.env`. Exportar las variables desde terminal, IDE o gestor de secretos. `backend/.env.example` contiene la plantilla local.

| Variable | Obligatoria | Uso |
| --- | --- | --- |
| `PORT` | No | Puerto HTTP; `8080` por defecto |
| `SPRING_DATASOURCE_URL` | Sí | URL JDBC MySQL |
| `SPRING_DATASOURCE_USERNAME` | Sí | Usuario de MySQL |
| `SPRING_DATASOURCE_PASSWORD` | Sí | Contraseña de MySQL |
| `JWT_SECRET_BASE64` | Sí | Clave Base64 estable de al menos 32 bytes |
| `CORS_ALLOWED_ORIGINS` | No | Orígenes separados por comas, sin barra final |
| `SMTP_HOST` | Para correo | Servidor SMTP |
| `SMTP_PORT` | No | Puerto SMTP; `587` por defecto |
| `SMTP_USERNAME` | Para correo | Usuario SMTP |
| `SMTP_PASSWORD` | Para correo | Contraseña SMTP |
| `MAIL_FROM` | Para correo | Dirección remitente |
| `APP_PUBLIC_FRONTEND_URL` | Para verificación | Frontend público usado en enlaces de correo |
| `MP_ACCESS_TOKEN` | Para pagos | Token Mercado Pago |
| `MP_CLIENT_ID` | Para OAuth | ID de aplicación Mercado Pago |
| `MP_CLIENT_SECRET` | Para OAuth | Secreto de aplicación Mercado Pago |
| `MP_OAUTH_REDIRECT_URI` | Para OAuth | URL pública de callback del frontend |
| `MP_NOTIFICATION_URL` | Para webhooks | URL pública del webhook |
| `MP_WEBHOOK_SECRET` | Para webhooks | Secreto para validar `x-signature` |
| `MP_TOKEN_ENCRYPTION_KEY` | Para OAuth | Clave Base64 utilizada para cifrar tokens de oferentes |
| `MP_OAUTH_TEST_TOKEN` | No | `true` para pedir credenciales de prueba |
| `MP_SEND_MARKETPLACE_FEE` | No | Envía comisión de marketplace; `true` por defecto |
| `MP_MARKETPLACE_FEE_PERCENT` | No | Porcentaje de comisión; `10` por defecto |
| `PAYMENT_SUCCESS_URL` | Para pagos | Retorno de pago aprobado |
| `PAYMENT_FAILURE_URL` | Para pagos | Retorno de pago rechazado |
| `PAYMENT_PENDING_URL` | Para pagos | Retorno de pago pendiente |
| `AWS_REGION` | No | Región AWS; `us-east-1` por defecto |
| `AWS_S3_BUCKET` | Para imágenes | Bucket de almacenamiento |
| `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` | Solo desarrollo local | Credenciales AWS locales |

En EC2 se recomienda usar el rol IAM de la instancia en vez de claves AWS locales. La clave JWT debe conservarse igual entre reinicios e instancias.

## 10. Ejecución local

Requisitos: Java 17, MySQL y Maven Wrapper.

1. Clonar y entrar al repositorio:

   ```bash
   git clone https://github.com/FeijooCiro4/space-venue-api.git
   cd space-venue-api
   ```

2. Crear la base de datos:

   ```sql
   CREATE DATABASE space_venue_db;
   ```

3. Generar una clave JWT:

   ```bash
   openssl rand -base64 32
   ```

4. Configurar las variables requeridas en Bash:

   ```bash
   export SPRING_DATASOURCE_URL='jdbc:mysql://localhost:3306/space_venue_db?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true'
   export SPRING_DATASOURCE_USERNAME='spacevenue'
   export SPRING_DATASOURCE_PASSWORD='<CONTRASENA_LOCAL>'
   export JWT_SECRET_BASE64='<CLAVE_BASE64_GENERADA>'
   ```

   En PowerShell usar `$env:NOMBRE_VARIABLE="valor"`.

5. Ejecutar:

   ```bash
   cd backend
   ./mvnw spring-boot:run
   ```

   En Windows:

   ```powershell
   cd backend
   .\mvnw.cmd spring-boot:run
   ```

6. Abrir Swagger en `http://localhost:8080/swagger-ui/index.html`.

## 11. Despliegue AWS

La configuración versionada despliega el backend a EC2 mediante GitHub Actions y AWS SSM.

- El workflow compila con Java 17 en pushes a `master` que afectan `backend/**`, `deploy/ec2/**` o el workflow.
- Permite ejecución manual.
- Usa credenciales AWS temporales mediante OIDC.
- Sube el JAR a S3 bajo `backend/<SHA>.jar`.
- Ejecuta `deploy/ec2/deploy.sh` en EC2 mediante SSM Run Command.
- Reinstala `app.jar` mediante systemd y conserva `app-prev.jar`.
- Verifica `/v3/api-docs`; si falla, restaura el JAR anterior.
- El servicio ejecuta `/opt/space-venue-api/app.jar` como usuario `spacevenue`.
- Las variables privadas viven en `/etc/space-venue-api/app.env`.

Variables de GitHub necesarias para el workflow:

- `AWS_REGION`
- `DEPLOY_BUCKET`
- `EC2_INSTANCE_ID`
- `AWS_DEPLOY_ROLE_ARN`
- `APP_SERVICE`, opcional, con `space-venue-api` como valor por defecto.
- `APP_DIR`, opcional, con `/opt/space-venue-api` como valor por defecto.

La distribución CloudFront, dominio, certificados, Elastic IP y reglas de red deben administrarse fuera de este repositorio.

## 12. Equipo

- Ciro Luciano Feijoo
- Marcos Hoyuelos
- Federico Facundo Huergo
- Lautaro Daniel Perez
