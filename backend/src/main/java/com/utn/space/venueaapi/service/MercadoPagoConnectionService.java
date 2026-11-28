package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.exceptions.InvalidDataException;
import com.utn.space.venueaapi.model.Consumer;
import com.utn.space.venueaapi.model.ECancellationReason;
import com.utn.space.venueaapi.model.ERoles;
import com.utn.space.venueaapi.model.MercadoPagoAccount;
import com.utn.space.venueaapi.model.Reservation;
import com.utn.space.venueaapi.model.ReservationStatus;
import com.utn.space.venueaapi.repository.ReservationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

// Lo que el oferente hace con su cuenta de Mercado Pago desde la app: conectarla, ver su estado y desconectarla
@Service
@RequiredArgsConstructor
public class MercadoPagoConnectionService {
    private final MercadoPagoAccountService accountService;
    private final ConsumerService consumerService;
    private final ReservationRepository reservationRepository;
    private final ReservationService reservationService;

    public String authorizationUrl(String username) {
        Consumer consumer = requireSeller(username);
        return accountService.authorizationUrl(consumer.getIdConsumer());
    }

    @Transactional
    public Map<String, Object> connect(String username, String code, String state) {
        Consumer consumer = requireSeller(username);
        MercadoPagoAccount account = accountService.connect(consumer, code, state);
        return MercadoPagoAccountService.toStatus(java.util.Optional.of(account));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> status(String username) {
        Consumer consumer = consumerService.findByUsername(username);
        return MercadoPagoAccountService.toStatus(accountService.findByConsumer(consumer.getIdConsumer()));
    }

    // Al desconectar, sus espacios dejan de mostrarse y de poder reservarse. Las reservas sin pagar se cancelan.
    // No se permite si hay reservas pagadas que no terminaron o reembolsos pendientes: hacen falta sus credenciales
    @Transactional
    public void disconnect(String username) {
        Consumer consumer = requireSeller(username);
        MercadoPagoAccount account = accountService.findByConsumer(consumer.getIdConsumer())
                .orElseThrow(() -> new InvalidDataException("No tenés una cuenta de Mercado Pago conectada."));

        List<Reservation> pagadas = reservationRepository.findActiveByOwnerAndStatusIn(consumer.getIdConsumer(),
                List.of(ReservationStatus.CONFIRMED, ReservationStatus.IN_PROGRESS));
        if (!pagadas.isEmpty()) {
            throw new InvalidDataException(pagadas.size() == 1
                    ? "Tenés una reserva pagada que todavía no terminó. No podés desconectar la cuenta hasta que termine o la canceles."
                    : "Tenés " + pagadas.size() + " reservas pagadas que todavía no terminaron. No podés desconectar la cuenta hasta que terminen o las canceles.");
        }
        boolean reembolsosPendientes = reservationRepository.findPendingRefundIds().stream()
                .map(reservationService::findById)
                .anyMatch(r -> r.getSpace().getConsumerOwner().getIdConsumer().equals(consumer.getIdConsumer()));
        if (reembolsosPendientes) {
            throw new InvalidDataException("Hay reembolsos de tus reservas que todavía se están procesando. Probá de nuevo más tarde.");
        }

        for (Reservation r : reservationRepository.findActiveByOwnerAndStatusIn(consumer.getIdConsumer(),
                List.of(ReservationStatus.TENTATIVE, ReservationStatus.PENDING_PAYMENT))) {
            reservationService.cancelReservation(r.getId(), ECancellationReason.OWNER);
        }
        accountService.delete(account);
    }

    private Consumer requireSeller(String username) {
        Consumer consumer = consumerService.findByUsername(username);
        ERoles rol = consumer.getCredentials().getRol();
        if (rol != ERoles.ROLE_OFFERER && rol != ERoles.ROLE_ADMIN) {
            throw new InvalidDataException("Solo los oferentes pueden conectar una cuenta de Mercado Pago.");
        }
        return consumer;
    }
}
