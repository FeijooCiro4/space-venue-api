package com.utn.space.venueaapi.service;

import com.utn.space.venueaapi.model.Notification;
import com.utn.space.venueaapi.repository.NotificationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@Service
public class NotificationStreamService {
    private static final long EMITTER_TIMEOUT_MS = 30 * 60 * 1000L;

    @Autowired
    private NotificationRepository notificationRepository;

    private final ConcurrentHashMap<Integer, CopyOnWriteArrayList<SseEmitter>> emitters =
            new ConcurrentHashMap<>();

    ///--------------------------------Metodos-------------------------------------------------------------
    ///
    public SseEmitter subscribe(Integer consumerId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        CopyOnWriteArrayList<SseEmitter> consumerEmitters =
                emitters.computeIfAbsent(consumerId, id -> new CopyOnWriteArrayList<>());
        consumerEmitters.add(emitter);

        Runnable remove = () -> removeEmitter(consumerId, emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(error -> remove.run());

        send(emitter, "connected", Map.of(
                "count", notificationRepository.countByConsumer_IdConsumerAndIsSeenFalse(consumerId)
        ));
        return emitter;
    }

    // Los avisos se mandan recién cuando la transacción que guardó la notificación hace commit.
    // Si se mandaran antes, el front podría pedir las notificaciones (o recibir el contador)
    // sin ver todavía la nueva, y si la transacción hace rollback avisaríamos algo que no existe.
    public void publishNewNotification(Notification notification) {
        Integer consumerId = notification.getConsumer().getIdConsumer();
        Map<String, Object> dto = toStreamDto(notification);
        runAfterCommit(() -> {
            long count = notificationRepository.countByConsumer_IdConsumerAndIsSeenFalse(consumerId);
            publish(consumerId, "notification", Map.of(
                    "count", count,
                    "notification", dto
            ));
        });
    }

    public void publishUnreadCount(Integer consumerId) {
        runAfterCommit(() -> {
            long count = notificationRepository.countByConsumer_IdConsumerAndIsSeenFalse(consumerId);
            publish(consumerId, "unread-count", Map.of("count", count));
        });
    }

    // Si hay una transacción activa, espera a que haga commit; si no, lo que se guardó ya está confirmado
    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    @Scheduled(fixedRate = 25000)
    public void sendHeartbeat() {
        emitters.forEach((consumerId, consumerEmitters) -> {
            for (SseEmitter emitter : consumerEmitters) {
                try {
                    emitter.send(SseEmitter.event().comment("keep-alive"));
                } catch (Exception e) {
                    removeEmitter(consumerId, emitter);
                }
            }
        });
    }

    private void publish(Integer consumerId, String eventName, Map<String, Object> data) {
        CopyOnWriteArrayList<SseEmitter> consumerEmitters = emitters.get(consumerId);
        if (consumerEmitters == null) {
            return;
        }
        for (SseEmitter emitter : consumerEmitters) {
            send(emitter, eventName, data);
        }
    }

    private void send(SseEmitter emitter, String eventName, Map<String, Object> data) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(data));
        } catch (Exception e) {
            emitter.completeWithError(e);
        }
    }

    private void removeEmitter(Integer consumerId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> consumerEmitters = emitters.get(consumerId);
        if (consumerEmitters == null) {
            return;
        }
        consumerEmitters.remove(emitter);
        if (consumerEmitters.isEmpty()) {
            emitters.remove(consumerId, consumerEmitters);
        }
    }

    private Map<String, Object> toStreamDto(Notification notification) {
        Map<String, Object> dto = new HashMap<>();
        dto.put("idNotification", notification.getIdNotification());
        dto.put("id", notification.getIdNotification());
        dto.put("message", notification.getMessage());
        dto.put("isSeen", notification.getIsSeen());
        dto.put("seen", notification.getIsSeen());
        dto.put("createdAt", notification.getCreatedAt() == null
                ? null
                : notification.getCreatedAt().atOffset(ZoneOffset.UTC).toInstant().toEpochMilli());
        dto.put("type", notification.getType() != null ? notification.getType().name() : null);
        dto.put("referenceId", notification.getReferenceId());
        return dto;
    }
}
