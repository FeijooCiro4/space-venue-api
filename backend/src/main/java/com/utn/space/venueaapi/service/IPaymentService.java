package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.model.Reservation;

public interface IPaymentService {
    // Crea la orden de pago en Mercado Pago a nombre del dueño del espacio y devuelve la URL del checkout
    String createCheckout(Reservation reservation);

    // Procesa un aviso de tipo "order" (API de Orders). mpUserId (user_id del aviso) indica con qué token consultarla;
    // puede ser null
    void processOrderNotification(String orderId, Long mpUserId) throws Exception;

    // Procesa un aviso de tipo "payment". mpUserId (user_id del aviso) y reservationHint (parámetro rid de la
    // notification_url de los pagos viejos con Preferences) indican con qué token consultarlo; pueden ser null
    void processNotification(Long paymentId, Long mpUserId, Integer reservationHint) throws Exception;

    // Consulta a Mercado Pago la última orden de la reserva y aplica el resultado (por si el aviso no llegó todavía)
    void syncReservationPayment(Integer reservationId) throws Exception;
}
