package co.vidacruz.triage.application;

import co.vidacruz.triage.domain.EstadoClinico;
import co.vidacruz.triage.domain.Paciente;
import java.time.Instant;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Puerto de persistencia. Las operaciones de cambio son condicionales (control optimista en SQL). */
public interface PacienteRepository {

    Mono<Paciente> insertar(Paciente paciente);

    Mono<Paciente> buscarPorId(UUID id);

    /** UPDATE ... WHERE id AND estado = anterior. Vacio si el estado ya no es el esperado. */
    Mono<Paciente> cambiarEstado(UUID id, EstadoClinico anterior, EstadoClinico nuevo, Instant ahora);

    /** UPDATE ... WHERE estado='REGISTRADO' AND NOT escalado. Vacio si no aplica (RN-03). */
    Mono<Paciente> escalar(UUID id, Instant ahora);

    /** Candidatos con SLA vencido (REGISTRADO, no escalados). */
    Flux<UUID> idsConSlaVencido(Instant ahora, int limite);
}
