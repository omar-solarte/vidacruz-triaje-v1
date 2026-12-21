package co.vidacruz.asistente.application;

import reactor.core.publisher.Mono;

/** Read model de urgencias (CQRS). Las operaciones de escritura son idempotentes. */
public interface VistaUrgenciasRepository {
    Mono<Void> marcarActivo(int nivelNumero, String pacienteId);

    Mono<Void> marcarAlta(int nivelNumero, String pacienteId);

    Mono<Void> registrarUltimoEvento(java.time.Instant ocurrido);

    Mono<EstadoUrgencias> consultar();
}
