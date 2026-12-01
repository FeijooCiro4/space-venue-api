package com.utn.space.venueaapi.model;

import com.fasterxml.jackson.annotation.JsonBackReference;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;

@Entity
@Table(name = "services")
@Getter @Setter
@AllArgsConstructor @NoArgsConstructor
@EqualsAndHashCode @ToString
public class SpaceServiceItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_service")
    private Integer id;

    private String description;
    private BigDecimal price;
    private Boolean isActive;

    @Column(name = "max_quantity")
    private Integer maxQuantity;

    // null (filas viejas) equivale a 1: no acumulable
    public Integer getMaxQuantity() { return maxQuantity == null ? 1 : maxQuantity; }

    @ManyToOne
    @JoinColumn(name = "idSpace")
    @JsonBackReference
    private Space space;
}
