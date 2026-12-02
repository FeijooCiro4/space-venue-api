package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.config.AppClock;
import com.utn.space.venueaapi.config.MercadoPagoProperties;
import com.utn.space.venueaapi.model.ECancellationReason;
import com.utn.space.venueaapi.model.PaymentModel;
import com.utn.space.venueaapi.model.Reservation;
import com.utn.space.venueaapi.model.records.CancellationRefundDTO;
import com.utn.space.venueaapi.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;

// Política de cancelación global.
// Solo hay reembolso si la reserva tiene un pago aprobado:
//   - Cancelada por el dueño o la plataforma -> 100% de lo pagado
//   - Cancelada por el cliente, sobre el total pagado: faltando >= 7 días -> 100%, >= 48 h -> 50%, < 48 h -> 0%
// La comisión de la plataforma es el 10% de lo que efectivamente se cobra: Mercado Pago devuelve la parte proporcional
// de la comisión en cada reembolso (con 50% de reembolso la plataforma se queda con la mitad de su comisión)
// El reembolso se pide a Mercado Pago automáticamente (ver RefundService)
@Service
@RequiredArgsConstructor
public class CancellationRefundService {
    private final PaymentRepository paymentRepository;
    private final MercadoPagoProperties mercadoPagoProperties;
    private final RefundService refundService;

    // Lo que correspondería si la reserva se cancelara ahora por ese motivo. No modifica nada
    public CancellationRefundDTO preview(Reservation reservation, ECancellationReason reason) {
        Optional<PaymentModel> payment = paymentRepository
                .findFirstByReservation_IdAndStatusOrderByCreatedAtAsc(reservation.getId(), "approved");
        if (payment.isEmpty()) {
            return new CancellationRefundDTO(false, 0, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        PaymentModel p = payment.get();
        BigDecimal paid = p.getTransactionAmount() != null ? p.getTransactionAmount() : reservation.getFinalPrice();
        BigDecimal fee = p.getMarketplaceFee() != null ? p.getMarketplaceFee() : commission(paid);
        return calculate(reason, paid, fee, reservation.getFromDate(), AppClock.now());
    }

    // Calcula el reembolso, lo guarda en la reserva (no la persiste: lo hace quien cancela)
    // y programa el reembolso en Mercado Pago para cuando se confirme la cancelación
    public CancellationRefundDTO applyRefundToReservation(Reservation reservation, ECancellationReason reason) {
        CancellationRefundDTO result = preview(reservation, reason);
        if (result.paid()) {
            reservation.setRefundPercentage(result.refundPercentage());
            reservation.setRefundAmount(result.refundAmount());
            reservation.setRefundPending(result.refundAmount().signum() > 0);
            if (result.refundAmount().signum() > 0) {
                refundService.refundAfterCommit(reservation.getId());
            }
        }
        return result;
    }

    // Comisión de la plataforma sobre un monto
    public BigDecimal commission(BigDecimal amount) {
        return amount.multiply(mercadoPagoProperties.getMarketplaceFeePercent())
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    private static CancellationRefundDTO calculate(ECancellationReason reason, BigDecimal paid, BigDecimal fee,
                                                   LocalDateTime fromDate, LocalDateTime now) {
        if (reason != ECancellationReason.CLIENT) {
            return new CancellationRefundDTO(true, 100, paid, BigDecimal.ZERO);
        }
        int percentage = clientRefundPercentage(Duration.between(now, fromDate));
        BigDecimal refund = paid.multiply(BigDecimal.valueOf(percentage))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        // Lo que le queda a la plataforma de su comisión después del reembolso
        BigDecimal commissionRetained = fee.multiply(BigDecimal.valueOf(100 - percentage))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return new CancellationRefundDTO(true, percentage, refund, commissionRetained);
    }

    private static int clientRefundPercentage(Duration untilStart) {
        if (untilStart.compareTo(Duration.ofDays(7)) >= 0) return 100;
        if (untilStart.compareTo(Duration.ofHours(48)) >= 0) return 50;
        return 0;
    }

    // Frase para el cliente sobre su reembolso (empieza con espacio para concatenar). Vacía si no había pagado
    public static String clientNotice(CancellationRefundDTO refund) {
        if (!refund.paid()) return "";
        if (refund.refundPercentage() == 0) return " Según la política de cancelación, no corresponde reembolso.";
        return " Se te va a reintegrar el " + refund.refundPercentage() + "% de lo pagado"
                + " (" + money(refund.refundAmount()) + ").";
    }

    // Frase para el dueño cuando cancela el cliente. Vacía si no había pagado
    public static String ownerNotice(CancellationRefundDTO refund) {
        if (!refund.paid()) return "";
        return " Al cliente se le reintegran " + money(refund.refundAmount()) + ".";
    }

    private static String money(BigDecimal amount) {
        return String.format(Locale.forLanguageTag("es-AR"), "$%,.2f", amount);
    }
}
