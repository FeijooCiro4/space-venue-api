package com.utn.space.venueaapi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mercadopago.client.payment.PaymentClient;
import com.mercadopago.core.MPRequestOptions;
import com.mercadopago.exceptions.MPApiException;
import com.mercadopago.resources.payment.Payment;
import com.mercadopago.resources.payment.PaymentFeeDetail;
import com.utn.space.venueaapi.config.AppClock;
import com.utn.space.venueaapi.config.ClientRedirectProperties;
import com.utn.space.venueaapi.config.MercadoPagoProperties;
import com.utn.space.venueaapi.model.*;
import com.utn.space.venueaapi.repository.PaymentRepository;
import com.utn.space.venueaapi.repository.ReservationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

// Cobro de las reservas con la API de Orders de Mercado Pago (checkout de Mercado Pago, con redirección).
// La orden se crea con el token del dueño del espacio: la plata va a su cuenta y la plataforma cobra marketplace_fee.
// El resultado se aplica cuando llega el aviso (webhook "order") o cuando el cliente vuelve del checkout (syncReservationPayment)
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentServiceImpl implements IPaymentService {
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    private final PaymentRepository paymentRepository;
    private final ReservationRepository reservationRepository;
    private final ClientRedirectProperties clientRedirectProperties;
    private final MercadoPagoProperties mercadoPagoProperties;
    private final MercadoPagoAccountService accountService;
    private final MercadoPagoOrdersClient ordersClient;
    private final CancellationRefundService cancellationRefundService;
    private final RefundService refundService;
    private final NotificationService notificationService;

    @Override
    public String createCheckout(Reservation reservation) {
        Space space = reservation.getSpace();
        MPRequestOptions sellerOptions = accountService.requestOptionsFor(space.getConsumerOwner());
        BigDecimal total = reservation.getFinalPrice().setScale(2, RoundingMode.HALF_UP);
        String reservationId = reservation.getId().toString();

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("title", truncate("Reserva de espacio: " + space.getNameSpace(), 150));
        item.put("unit_price", total.toPlainString());
        item.put("quantity", 1);
        item.put("external_code", reservationId);

        Map<String, Object> online = new LinkedHashMap<>();
        // Se agrega el id de la reserva para que la pantalla de resultado sepa cuál consultar
        putUrl(online, "success_url", clientRedirectProperties.getPaymentSuccessUrl(), reservationId);
        putUrl(online, "failure_url", clientRedirectProperties.getPaymentFailureUrl(), reservationId);
        putUrl(online, "pending_url", clientRedirectProperties.getPaymentPendingUrl(), reservationId);
        if (online.containsKey("success_url")) {
            online.put("auto_return", "approved");
        }

        // Comisión de la plataforma. No se manda si MP_SEND_MARKETPLACE_FEE=false o si el porcentaje es 0
        BigDecimal fee = cancellationRefundService.commission(total);
        boolean sendFee = mercadoPagoProperties.isSendMarketplaceFee() && fee.signum() > 0;

        // Sin efectivo (Rapipago, Pago Fácil): esos pagos quedan pendientes días y no respetan el plazo de pago.
        // Con comisión, tampoco tarjetas: en sandbox Mercado Pago rechaza los pagos con tarjeta que llevan comisión,
        // así que solo queda el dinero en cuenta (decisión del proyecto)
        List<String> notAllowed = sendFee
                ? List.of("ticket", "atm", "credit_card", "debit_card", "prepaid_card")
                : List.of("ticket", "atm");
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("online", online);
        config.put("payment_method", Map.of("not_allowed_types", notAllowed));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "online");
        body.put("processing_mode", "manual");
        body.put("external_reference", reservationId);
        body.put("description", truncate("Pago de la reserva nro " + reservationId + " en " + space.getNameSpace(), 150));
        body.put("total_amount", total.toPlainString());
        body.put("items", List.of(item));
        body.put("config", config);

        if (sendFee) {
            body.put("marketplace_fee", fee.toPlainString());
        }
        if (reservation.getPaymentDeadline() != null) {
            // El checkout deja de funcionar al vencer el plazo de pago (la API pide una duración, ej. PT90M)
            long minutes = Duration.between(AppClock.now(), reservation.getPaymentDeadline()).toMinutes();
            body.put("expiration_time", "PT" + Math.max(1, minutes) + "M");
        }

        JsonNode order;
        try {
            order = ordersClient.create(body, sellerOptions.getAccessToken(),
                    "checkout-" + reservationId + "-" + UUID.randomUUID());
        } catch (MercadoPagoOrdersClient.ApiException e) {
            log.error("Mercado Pago rechazó la orden de la reserva {}: {}", reservationId, e.getMessage());
            throw e;
        }
        String orderId = order.path("id").asText();
        reservationRepository.updateMpOrderId(reservation.getId(), orderId);
        log.info("Orden de Mercado Pago {} creada para la reserva {}", orderId, reservationId);
        return order.path("checkout_url").asText();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void processOrderNotification(String orderId, Long mpUserId) throws Exception {
        // Con qué token se consulta: el de la cuenta del aviso o el del dueño de la reserva que tiene esa orden
        Optional<MercadoPagoAccount> account = accountService.findByMpUserId(mpUserId);
        if (account.isEmpty()) {
            account = reservationRepository.findFirstByMpOrderId(orderId)
                    .flatMap(r -> accountService.findByConsumer(r.getSpace().getConsumerOwner().getIdConsumer()));
        }
        if (account.isEmpty()) {
            log.warn("Aviso de la orden {} sin una cuenta conectada a la cual asociarlo. Se ignora.", orderId);
            return;
        }
        processOrder(orderId, account.get());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void syncReservationPayment(Integer reservationId) throws Exception {
        Reservation reservation = reservationRepository.findById(reservationId).orElse(null);
        if (reservation == null || reservation.getMpOrderId() == null) return;
        Optional<MercadoPagoAccount> account =
                accountService.findByConsumer(reservation.getSpace().getConsumerOwner().getIdConsumer());
        if (account.isEmpty()) return;
        processOrder(reservation.getMpOrderId(), account.get());
    }

    // Nunca se confía en el aviso: la orden y sus pagos se consultan a Mercado Pago con el token del vendedor
    private void processOrder(String orderId, MercadoPagoAccount account) throws Exception {
        MPRequestOptions sellerOptions = accountService.requestOptionsFor(account);
        JsonNode order;
        try {
            order = ordersClient.get(orderId, sellerOptions.getAccessToken());
        } catch (MercadoPagoOrdersClient.ApiException e) {
            if (e.getStatus() == 404) {
                log.warn("La orden {} no existe en la cuenta {}. Se ignora.", orderId, account.getMpUserId());
                return;
            }
            throw e;
        }
        for (JsonNode tx : order.path("transactions").path("payments")) {
            // reference_id es el id del pago (/v1/payments); no está hasta que el cliente intenta pagar
            Long paymentId = parseLong(tx.path("reference_id").asText(null));
            if (paymentId == null) continue;
            Payment mpPayment = fetchPayment(paymentId, sellerOptions, account);
            if (mpPayment != null) {
                applyPayment(mpPayment, sellerOptions, null, orderId, tx.path("id").asText(null));
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void processNotification(Long paymentId, Long mpUserId, Integer reservationHint) throws Exception {
        Optional<MercadoPagoAccount> account = accountService.findByMpUserId(mpUserId);
        if (account.isEmpty() && reservationHint != null) {
            account = reservationRepository.findById(reservationHint)
                    .flatMap(r -> accountService.findByConsumer(r.getSpace().getConsumerOwner().getIdConsumer()));
        }
        if (account.isEmpty()) {
            log.warn("Aviso del pago {} sin una cuenta conectada a la cual asociarlo. Se ignora.", paymentId);
            return;
        }
        MPRequestOptions sellerOptions = accountService.requestOptionsFor(account.get());
        Payment mpPayment = fetchPayment(paymentId, sellerOptions, account.get());
        if (mpPayment != null) {
            applyPayment(mpPayment, sellerOptions, reservationHint, null, null);
        }
    }

    private Payment fetchPayment(Long paymentId, MPRequestOptions sellerOptions, MercadoPagoAccount account) throws MPApiException, com.mercadopago.exceptions.MPException {
        try {
            return new PaymentClient().get(paymentId, sellerOptions);
        } catch (MPApiException e) {
            if (e.getStatusCode() == 404) {
                log.warn("El pago {} no existe en la cuenta {}. Se ignora.", paymentId, account.getMpUserId());
                return null;
            }
            throw e;
        }
    }

    // Guarda el pago y, la primera vez que se ve aprobado, confirma la reserva (o lo devuelve si llegó tarde o duplicado)
    private void applyPayment(Payment mpPayment, MPRequestOptions sellerOptions, Integer reservationHint,
                              String orderId, String transactionId) throws Exception {
        Long paymentId = mpPayment.getId();
        Integer reservationId = parseInt(mpPayment.getExternalReference());
        if (reservationId == null || (reservationHint != null && !reservationHint.equals(reservationId))) {
            log.warn("El pago {} no corresponde a una reserva (external_reference={}).", paymentId, mpPayment.getExternalReference());
            return;
        }
        Reservation reservation = reservationRepository.findByIdForUpdate(reservationId).orElse(null);
        if (reservation == null) {
            log.warn("El pago {} apunta a la reserva {} que no existe.", paymentId, reservationId);
            return;
        }
        // El pago tiene que haberse cobrado en la cuenta del dueño de ese espacio
        Optional<MercadoPagoAccount> ownerAccount = accountService.findByConsumer(reservation.getSpace().getConsumerOwner().getIdConsumer());
        if (ownerAccount.isEmpty() || !ownerAccount.get().getMpUserId().equals(mpPayment.getCollectorId())) {
            log.warn("El pago {} no se cobró en la cuenta del dueño de la reserva {}. Se ignora.", paymentId, reservationId);
            return;
        }

        PaymentModel payment = paymentRepository.findById(paymentId).orElseGet(PaymentModel::new);
        boolean wasApproved = "approved".equals(payment.getStatus());
        payment.setIdPayment(paymentId);
        payment.setReservation(reservation);
        payment.setPaymentMethodType(mpPayment.getPaymentTypeId());
        payment.setPaymentMethodId(mpPayment.getPaymentMethodId());
        payment.setStatus(mpPayment.getStatus());
        payment.setStatusDetail(mpPayment.getStatusDetail());
        payment.setCurrencyCode(mpPayment.getCurrencyId());
        payment.setTransactionAmount(mpPayment.getTransactionAmount());
        if (mpPayment.getTransactionAmountRefunded() != null) {
            payment.setTotalRefundedAmount(mpPayment.getTransactionAmountRefunded());
        }
        payment.setMarketplaceFee(marketplaceFee(mpPayment));
        payment.setExternalReference(mpPayment.getExternalReference());
        if (mpPayment.getTransactionDetails() != null) {
            payment.setNetReceivedAmount(mpPayment.getTransactionDetails().getNetReceivedAmount());
        }
        if (orderId != null) payment.setMpOrderId(orderId);
        if (transactionId != null) payment.setMpTransactionId(transactionId);
        paymentRepository.save(payment);
        if (!wasApproved) {
            log.info("Pago {} de la reserva {}: {}", paymentId, reservationId, mpPayment.getStatus());
        }

        // Efectos sobre la reserva, solo la primera vez que se ve aprobado
        if (!"approved".equals(mpPayment.getStatus()) || wasApproved) return;

        boolean otherApproved = paymentRepository.findAllByReservation_Id(reservationId).stream()
                .anyMatch(p -> !p.getIdPayment().equals(payment.getIdPayment()) && "approved".equals(p.getStatus()));

        if (reservation.getStatus() == ReservationStatus.PENDING_PAYMENT && !otherApproved) {
            reservation.setStatus(ReservationStatus.CONFIRMED);
            reservation.setPaymentDeadline(null);
            reservationRepository.save(reservation);
            Consumer client = reservation.getConsumer();
            String espacio = reservation.getSpace().getNameSpace();
            notificationService.createNotification(client,
                    "Recibimos tu pago. Tu reserva en " + espacio + " del " + reservation.getFromDate().format(FECHA) + " está confirmada.",
                    ENotificationType.RESERVATION_CONFIRMED, reservationId);
            notificationService.createNotification(reservation.getSpace().getConsumerOwner(),
                    client.getFirstname() + " " + client.getLastname() + " pagó la reserva en " + espacio
                            + " del " + reservation.getFromDate().format(FECHA) + ". La reserva está confirmada.",
                    ENotificationType.RESERVATION_CONFIRMED, reservationId);
            return;
        }

        // Pago que llegó tarde (la reserva ya se canceló o venció) o pago duplicado: se devuelve completo
        refundService.refundWholePayment(payment, sellerOptions);
        notificationService.createNotification(reservation.getConsumer(),
                "Recibimos un pago para tu reserva \"" + reservation.getTitle() + "\" pero "
                        + (otherApproved ? "ya estaba pagada" : "ya no estaba disponible para pagar")
                        + ". Te devolvemos el total del pago.",
                ENotificationType.RESERVATION_CANCELLED, reservationId);
    }

    // Comisión que cobró la plataforma en este pago (fee_details de tipo application_fee).
    // Si no se cobró (MP_SEND_MARKETPLACE_FEE=false) se guarda la que correspondía, para calcular los reembolsos
    private BigDecimal marketplaceFee(Payment mpPayment) {
        if (mpPayment.getFeeDetails() != null) {
            for (PaymentFeeDetail fee : mpPayment.getFeeDetails()) {
                if ("application_fee".equals(fee.getType()) && fee.getAmount() != null) return fee.getAmount();
            }
        }
        return mpPayment.getTransactionAmount() == null ? null : cancellationRefundService.commission(mpPayment.getTransactionAmount());
    }

    private static void putUrl(Map<String, Object> target, String key, String url, String reservationId) {
        if (url == null || url.isBlank()) return;
        target.put(key, url + (url.contains("?") ? "&" : "?") + "reserva=" + reservationId);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static Integer parseInt(String value) {
        try {
            return value == null ? null : Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long parseLong(String value) {
        try {
            return value == null || value.isBlank() ? null : Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
