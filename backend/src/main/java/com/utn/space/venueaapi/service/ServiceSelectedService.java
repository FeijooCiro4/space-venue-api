package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.exceptions.IdNotFoundException;
import com.utn.space.venueaapi.exceptions.InvalidReservationException;
import com.utn.space.venueaapi.model.Reservation;
import com.utn.space.venueaapi.model.ServiceSelected;
import com.utn.space.venueaapi.model.SpaceServiceItem;
import com.utn.space.venueaapi.model.records.SelectServiceDTO;
import com.utn.space.venueaapi.model.records.ServiceSelectedDTO;
import com.utn.space.venueaapi.repository.ServiceSelectedRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

@RequiredArgsConstructor
@Service
public class ServiceSelectedService {
    private final ServiceSelectedRepository serviceSelectedRepository;
    private final ReservationService reservationService;
    private final SpaceServiceItemService spaceServiceItemService;

    public List<ServiceSelectedDTO> getServicesSelectedOfReservation(Integer idReservation) {
        return serviceSelectedRepository.findServiceSelectedByIdReservation(idReservation);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void insertListOfServicesSelectedInAReservation(Integer idReservation, List<SelectServiceDTO> selections) {
        Reservation reservation = reservationService.findByIdForUpdate(idReservation);
        reservationService.requireEditable(reservation);
        if (selections == null || selections.isEmpty()) {
            throw new InvalidReservationException("Debe seleccionar al menos un servicio del catálogo.");
        }
        BigDecimal base = bookedBasePrice(reservation);
        List<ServiceSelected> additions = new ArrayList<>();
        var ids = new HashSet<Integer>();
        Map<Integer, ServiceSelected> existingByServiceId = new HashMap<>();
        for (ServiceSelected selected : reservation.getServices()) {
            if (selected.getIdService() != null) {
                existingByServiceId.putIfAbsent(selected.getIdService(), selected);
            }
        }
        Map<Integer, Integer> quantitiesToUpdate = new HashMap<>();
        for (SelectServiceDTO selection : selections) {
            Integer idService = selection == null ? null : selection.idService();
            if (idService == null || idService <= 0 || !ids.add(idService)) {
                throw new InvalidReservationException("Los IDs de servicios deben ser positivos y no repetidos.");
            }
            var item = spaceServiceItemService.findById(idService);
            if (!item.getSpace().getIdSpace().equals(reservation.getSpace().getIdSpace())
                    || !Boolean.TRUE.equals(item.getIsActive())) {
                throw new InvalidReservationException("El servicio debe estar activo y pertenecer al espacio reservado.");
            }
            if (item.getPrice() == null || item.getPrice().signum() < 0) {
                throw new InvalidReservationException("El servicio del catálogo no tiene un precio válido.");
            }
            int quantity = validateSelection(item, reservation, selection.quantity());
            ServiceSelected existing = existingByServiceId.get(idService);
            if (existing == null) {
                additions.add(new ServiceSelected(item, reservation, quantity));
            } else {
                int combinedQuantity = existing.getQuantity() + quantity;
                if (combinedQuantity > item.getMaxQuantity()) {
                    throw quantityLimitExceeded(item);
                }
                quantitiesToUpdate.put(idService, combinedQuantity);
            }
        }
        // Validar la lista completa antes de modificar la colección administrada.
        quantitiesToUpdate.forEach((idService, quantity) ->
                existingByServiceId.get(idService).setQuantity(quantity));
        reservation.getServices().addAll(additions);
        recalculateTotal(reservation, base);
        // La relación cascade ALL guarda las selecciones junto al total en esta transacción.
    }

    static int validateSelection(SpaceServiceItem item, Reservation reservation, Integer requestedQuantity) {
        if (!item.getSpace().getIdSpace().equals(reservation.getSpace().getIdSpace())
                || !Boolean.TRUE.equals(item.getIsActive())) {
            throw new InvalidReservationException("El servicio debe estar activo y pertenecer al espacio reservado.");
        }
        if (item.getPrice() == null || item.getPrice().signum() < 0) {
            throw new InvalidReservationException("El servicio del catálogo no tiene un precio válido.");
        }
        int quantity = requestedQuantity == null ? 1 : requestedQuantity;
        if (quantity < 1) {
            throw new InvalidReservationException("La cantidad del servicio debe ser al menos 1.");
        }
        if (quantity > item.getMaxQuantity()) {
            throw quantityLimitExceeded(item);
        }
        if (quantity > 99) {
            throw new InvalidReservationException("La cantidad del servicio no puede superar 99.");
        }
        return quantity;
    }

    private static InvalidReservationException quantityLimitExceeded(SpaceServiceItem item) {
        return new InvalidReservationException("Solo se pueden contratar hasta " + item.getMaxQuantity()
                + " unidades de «" + item.getDescription() + "»");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void updateQuantity(Integer idServiceSelected, Integer quantity) {
        ServiceSelected selected = serviceSelectedRepository.findById(idServiceSelected)
                .orElseThrow(() -> new IdNotFoundException("el servicio seleccionado", idServiceSelected));
        Reservation reservation = reservationService.findByIdForUpdate(selected.getReservation().getId());
        reservationService.requireEditable(reservation);
        BigDecimal base = bookedBasePrice(reservation);
        if (quantity == null || quantity < 1) {
            throw new InvalidReservationException("La cantidad del servicio debe ser al menos 1.");
        }

        SpaceServiceItem item = null;
        if (selected.getIdService() != null) {
            try {
                item = spaceServiceItemService.findById(selected.getIdService());
            } catch (IdNotFoundException ignored) {
                // El catálogo puede borrarse físicamente mientras la línea histórica permanece.
            }
        }
        int maxQuantity = item == null ? 1 : item.getMaxQuantity();
        if (quantity > maxQuantity) {
            throw item == null
                    ? new InvalidReservationException("La cantidad del servicio debe ser 1 porque el servicio ya no está disponible.")
                    : quantityLimitExceeded(item);
        }
        if (quantity > 99) {
            throw new InvalidReservationException("La cantidad del servicio no puede superar 99.");
        }
        if (quantity > selected.getQuantity() && item != null && !Boolean.TRUE.equals(item.getIsActive())) {
            throw new InvalidReservationException("El servicio seleccionado no está activo.");
        }
        selected.setQuantity(quantity);
        recalculateTotal(reservation, base);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteServiceSelectedForAReservation(Integer id) {
        var selected = serviceSelectedRepository.findById(id)
                .orElseThrow(() -> new IdNotFoundException("el servicio seleccionado", id));
        Reservation reservation = reservationService.findByIdForUpdate(selected.getReservation().getId());
        reservationService.requireEditable(reservation);
        BigDecimal base = bookedBasePrice(reservation);
        if (!reservation.getServices().removeIf(service -> service.getId().equals(id))) {
            throw new IdNotFoundException("el servicio seleccionado", id);
        }
        recalculateTotal(reservation, base);
        // orphanRemoval borra el registro sin dejarlo en la colección del padre.
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteSelectedServiceByReserveId(Integer idReservation) {
        Reservation reservation = reservationService.findByIdForUpdate(idReservation);
        reservationService.requireEditable(reservation);
        BigDecimal base = bookedBasePrice(reservation);
        reservation.getServices().clear();
        recalculateTotal(reservation, base);
    }

    private BigDecimal selectedTotal(Reservation reservation) {
        return reservation.getServices().stream()
                .map(service -> service.getPriceAtReservation().multiply(BigDecimal.valueOf(service.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal bookedBasePrice(Reservation reservation) {
        // Conservar el alquiler ya cotizado aunque el dueño cambie después la tarifa del espacio.
        BigDecimal base = reservation.getFinalPrice().subtract(selectedTotal(reservation));
        if (base.signum() < 0) {
            throw new InvalidReservationException("El total de la reserva es inconsistente con sus servicios.");
        }
        return base;
    }

    private void recalculateTotal(Reservation reservation, BigDecimal base) {
        reservation.setFinalPrice(base.add(selectedTotal(reservation)));
    }
}
