package com.utn.space.venueaapi.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;

/// Este objeto guarda los servicios asociados a una cuenta en el momento de su reserva con el precio que tenian
@Entity
@Table(name = "servicesselected")
@Getter @Setter
@AllArgsConstructor @NoArgsConstructor
@EqualsAndHashCode @ToString
public class ServiceSelected {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "idServiceSelected")
    private Integer id;

    @Column(name = "price_at_reservation")
    private BigDecimal priceAtReservation;

    @Column(name = "id_service")
    private Integer idService;

    @Column(name = "quantity")
    private Integer quantity;

    @Column(name = "descriptionFrozen")
    String descriptionFrozen;

    @ManyToOne
    @JoinColumn(name = "id_reservation")
    @ToString.Exclude
    @JsonIgnore
    private Reservation reservation;

    // null (filas viejas) equivale a 1
    public Integer getQuantity() { return quantity == null ? 1 : quantity; }

    @Transient
    @JsonIgnore
    public BigDecimal getLineTotal() {
        return priceAtReservation.multiply(BigDecimal.valueOf(getQuantity()));
    }

    public ServiceSelected(SpaceServiceItem item, Reservation res, int quantity) {
        this.priceAtReservation = item.getPrice();
        this.idService = item.getId();
        this.quantity = quantity;
        this.descriptionFrozen=item.getDescription();
        this.reservation=res;
    }
}
