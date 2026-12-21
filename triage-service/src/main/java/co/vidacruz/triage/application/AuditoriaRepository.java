package co.vidacruz.triage.application;

import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Auditoria append-only: solo existen operaciones de insercion y lectura (RN-04). */
public interface AuditoriaRepository {
    Mono<Void> registrar(AuditoriaEntrada entrada);

    Flux<AuditoriaEntrada> listarPorPaciente(UUID pacienteId);
}
