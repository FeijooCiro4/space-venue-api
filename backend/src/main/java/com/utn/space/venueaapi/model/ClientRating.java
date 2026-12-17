package com.utn.space.venueaapi.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.utn.space.venueaapi.config.AppClock;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@AllArgsConstructor
@Data
@Entity
@NoArgsConstructor
@Table(
        name = "client_ratings",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_client_rating_client_offerer",
                columnNames = {"id_client", "id_offerer"}
        )
)
public class ClientRating {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_client_rating")
    private Integer idClientRating;

    ///-----------------------------------------Links con otras entidades---------------------------------------
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_reservation", nullable = false)
    @JsonIgnoreProperties({"services", "consumer", "space"})
    private Reservation reservation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_client", nullable = false)
    @JsonIgnoreProperties({"credentials", "reservations", "password"})
    private Consumer client;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_offerer", nullable = false)
    @JsonIgnoreProperties({"credentials", "reservations", "password"})
    private Consumer offerer;

    ///----------------------------------Información de la Calificación---------------------------------------------------
    @Column(name = "score", nullable = false)
    private Byte score;

    @Column(name = "private_comment", length = 500)
    private String privateComment;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = AppClock.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = AppClock.now();
    }
}
