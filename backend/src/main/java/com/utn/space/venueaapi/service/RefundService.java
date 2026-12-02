package com.utn.space.venueaapi.service;

import com.mercadopago.client.payment.PaymentRefundClient;
import com.mercadopago.core.MPRequestOptions;
import com.utn.space.venueaapi.model.PaymentModel;
import com.utn.space.venueaapi.model.PaymentRefund;
import com.utn.space.venueaapi.model.Reservation;
import com.utn.space.venueaapi.repository.PaymentRefundRepository;
import com.utn.space.venueaapi.repository.PaymentRepository;
import com.utn.space.venueaapi.repository.ReservationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

// Reembolsos en Mercado Pago. Se hacen con el token del oferente que cobró el pago.
// Al cancelar una reserva pagada, CancellationRefundService deja refundAmount y refundPending = true; el reembolso real
// se pide recién cuando se confirma la transacción de la cancelación (así no se devuelve plata de una cancelación que falló).
// Si Mercado Pago falla, la reserva queda con refundPending = true y se reintenta cada 10 minutos
@Slf4j
@Service
@RequiredArgsConstructor
public class RefundService {
    // El pago simulado del front usaba como id 9.000.000.000 + id de la reserva: no existe en Mercado Pago.
    // Ojo: los ids reales de Mercado Pago también son mayores a 9.000.000.000, por eso se compara exacto
    private static final long SIMULATED_PAYMENT_ID_BASE = 9_000_000_000L;

    // Mensaje de error con la respuesta de Mercado Pago (el de MPApiException solo dice "Api error")
    static String describe(Exception e) {
        if (e instanceof com.mercadopago.exceptions.MPApiException api && api.getApiResponse() != null) {
            return "HTTP " + api.getStatusCode() + " " + api.getApiResponse().getContent();
        }
        return e.getMessage();
    }

    private static boolean isSimulated(PaymentModel payment, Integer reservationId) {
        return payment.getIdPayment() == SIMULATED_PAYMENT_ID_BASE + reservationId;
    }

    private final PaymentRepository paymentRepository;
    private final PaymentRefundRepository paymentRefundRepository;
    private final ReservationRepository reservationRepository;
    private final MercadoPagoAccountService accountService;
    private final MercadoPagoOrdersClient ordersClient;

    // Para que las llamadas internas pasen por el proxy transaccional
    @Autowired
    @Lazy
    private RefundService self;

    // Programa el reembolso de la reserva para cuando termine bien la transacción actual
    public void refundAfterCommit(Integer reservationId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    self.executePendingRefund(reservationId);
                }
            });
        } else {
            self.executePendingRefund(reservationId);
        }
    }

    // Reintenta los reembolsos que quedaron pendientes
    @Scheduled(fixedRate = 10 * 60 * 1000L, initialDelay = 2 * 60 * 1000L)
    public void retryPendingRefunds() {
        for (Integer id : reservationRepository.findPendingRefundIds()) {
            self.executePendingRefund(id);
        }
    }

    // Pide a Mercado Pago el reembolso calculado al cancelar (refundAmount). Nunca lanza: si falla queda pendiente
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void executePendingRefund(Integer reservationId) {
        try {
            Reservation reservation = reservationRepository.findByIdForUpdate(reservationId).orElse(null);
            if (reservation == null || !Boolean.TRUE.equals(reservation.getRefundPending())) return;
            BigDecimal amount = reservation.getRefundAmount();
            if (amount == null || amount.signum() <= 0) {
                reservation.setRefundPending(false);
                reservationRepository.save(reservation);
                return;
            }
            Optional<PaymentModel> approved = paymentRepository
                    .findFirstByReservation_IdAndStatusOrderByCreatedAtAsc(reservationId, "approved");
            if (approved.isEmpty()) {
                log.warn("La reserva {} tiene un reembolso pendiente pero no un pago aprobado", reservationId);
                return;
            }
            PaymentModel payment = approved.get();
            if (isSimulated(payment, reservationId)) {
                // Pago simulado de antes de la integración: no hay nada que devolver en Mercado Pago
                reservation.setRefundPending(false);
                reservationRepository.save(reservation);
                return;
            }
            MPRequestOptions options = accountService.requestOptionsFor(reservation.getSpace().getConsumerOwner());
            refund(payment, amount, options, "refund-reservation-" + reservationId);
            reservation.setRefundPending(false);
            reservationRepository.save(reservation);
            log.info("Reembolso de {} hecho para la reserva {}", amount, reservationId);
        } catch (Exception e) {
            log.warn("No se pudo hacer el reembolso de la reserva {} (se reintenta más tarde): {}", reservationId, describe(e));
        }
    }

    // Devuelve el total de un pago (por ejemplo, un pago que llegó cuando la reserva ya estaba cancelada).
    // Usar dentro de una transacción
    @Transactional(propagation = Propagation.MANDATORY)
    public void refundWholePayment(PaymentModel payment, MPRequestOptions sellerOptions) throws Exception {
        refund(payment, payment.getTransactionAmount(), sellerOptions, "refund-payment-" + payment.getIdPayment());
    }

    private void refund(PaymentModel payment, BigDecimal amount, MPRequestOptions sellerOptions, String idempotencyKey) throws Exception {
        if (payment.getMpOrderId() != null && payment.getMpTransactionId() != null) {
            refundOrder(payment, amount, sellerOptions, idempotencyKey);
            return;
        }
        // Pagos viejos, hechos con Preferences (sin orden). En sandbox esto falla con los tokens APP_USR- de usuarios
        // de prueba ("Unauthorized use of live credentials")
        // La clave de idempotencia evita un reembolso doble si se reintenta después de un error
        MPRequestOptions options = MPRequestOptions.builder()
                .accessToken(sellerOptions.getAccessToken())
                .customHeaders(new HashMap<>(Map.of("X-Idempotency-Key", idempotencyKey)))
                .build();
        com.mercadopago.resources.payment.PaymentRefund mpRefund =
                new PaymentRefundClient().refund(payment.getIdPayment(), amount, options);

        if (!paymentRefundRepository.existsById(mpRefund.getId())) {
            PaymentRefund localRefund = new PaymentRefund();
            localRefund.setIdPaymentRefund(mpRefund.getId());
            localRefund.setPayment(payment);
            localRefund.setAmountRefunded(mpRefund.getAmount());
            localRefund.setStatus(mpRefund.getStatus());
            paymentRefundRepository.save(localRefund);

            BigDecimal refunded = payment.getTotalRefundedAmount() == null ? BigDecimal.ZERO : payment.getTotalRefundedAmount();
            payment.setTotalRefundedAmount(refunded.add(mpRefund.getAmount()));
            paymentRepository.save(payment);
        }
    }

    // Reembolso por la API de Orders. Mercado Pago descuenta la parte proporcional de la comisión de la plataforma
    private void refundOrder(PaymentModel payment, BigDecimal amount, MPRequestOptions sellerOptions, String idempotencyKey) {
        com.fasterxml.jackson.databind.JsonNode order = ordersClient.refund(payment.getMpOrderId(),
                payment.getMpTransactionId(), amount, sellerOptions.getAccessToken(), idempotencyKey);

        BigDecimal refunded = payment.getTotalRefundedAmount() == null ? BigDecimal.ZERO : payment.getTotalRefundedAmount();
        for (com.fasterxml.jackson.databind.JsonNode r : order.path("transactions").path("refunds")) {
            if (!payment.getMpTransactionId().equals(r.path("transaction_id").asText())) continue;
            String referenceId = r.path("reference_id").asText("");
            if (referenceId.isBlank()) {
                log.warn("Mercado Pago no informó el id del reembolso de la orden {}", payment.getMpOrderId());
                continue;
            }
            Long refundId = Long.valueOf(referenceId);
            if (paymentRefundRepository.existsById(refundId)) continue;
            PaymentRefund localRefund = new PaymentRefund();
            localRefund.setIdPaymentRefund(refundId);
            localRefund.setPayment(payment);
            localRefund.setAmountRefunded(new BigDecimal(r.path("amount").asText("0")));
            localRefund.setStatus(r.path("status").asText("processed"));
            paymentRefundRepository.save(localRefund);
            refunded = refunded.add(localRefund.getAmountRefunded());
        }
        payment.setTotalRefundedAmount(refunded);
        paymentRepository.save(payment);
    }
}
