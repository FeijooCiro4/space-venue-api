package com.utn.space.venueaapi.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

// Ejecuta acciones hacia afuera (avisos SSE, mails) recién cuando la transacción en curso hace commit.
// Así no se avisa de algo que todavía no se ve en la BDD, ni de algo que después hace rollback.
// Si no hay transacción activa, lo guardado ya está confirmado y la acción se ejecuta en el momento.
public final class AfterCommit {
    private static final Logger log = LoggerFactory.getLogger(AfterCommit.class);

    private AfterCommit() {
    }

    public static void run(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    // Lo guardado ya está confirmado: si el aviso falla, se registra y no se
                    // convierte en un error de la operación que el usuario ya completó
                    try {
                        action.run();
                    } catch (RuntimeException e) {
                        log.error("Falló una acción posterior al commit", e);
                    }
                }
            });
        } else {
            action.run();
        }
    }
}
