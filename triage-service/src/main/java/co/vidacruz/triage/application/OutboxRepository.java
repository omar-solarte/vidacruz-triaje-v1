package co.vidacruz.triage.application;

import reactor.core.publisher.Mono;

public interface OutboxRepository {
    /** Debe ejecutarse dentro de la misma transaccion que el cambio de estado (Transactional Outbox). */
    Mono<Void> guardar(EventoTriaje evento);
}
