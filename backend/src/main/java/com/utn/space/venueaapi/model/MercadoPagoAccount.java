package com.utn.space.venueaapi.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

// Cuenta de Mercado Pago conectada por un oferente (o admin) mediante OAuth.
// Los pagos de las reservas de sus espacios se cobran en esta cuenta y la plataforma se queda con su comisión.
// Los tokens se guardan cifrados (ver MercadoPagoTokenCipher)
@Entity
@Table(name = "mp_accounts")
@Data
@NoArgsConstructor
public class MercadoPagoAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_mp_account")
    private Integer id;

    @OneToOne(optional = false)
    @JoinColumn(name = "idConsumer", nullable = false, unique = true)
    private Consumer consumer;

    // user_id de la cuenta en Mercado Pago. Llega en las notificaciones de pago
    @Column(name = "mp_user_id", nullable = false, unique = true)
    private Long mpUserId;

    @Column(name = "access_token", nullable = false, length = 1024)
    private String accessTokenEncrypted;

    @Column(name = "refresh_token", length = 1024)
    private String refreshTokenEncrypted;

    @Column(name = "public_key", length = 255)
    private String publicKey;

    @Column(name = "live_mode")
    private Boolean liveMode;

    // Vencimiento del access token (hora argentina, como el resto de las fechas)
    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "connected_at", nullable = false)
    private LocalDateTime connectedAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
