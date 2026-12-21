package co.vidacruz.asistente.application;

import io.micrometer.core.instrument.MeterRegistry;
import reactor.core.publisher.Mono;

/** Proyector de eventos a la vista de Redis (RF-04B). Idempotente: SADD/SREM. */
public class VistaUrgenciasService {

    private final VistaUrgenciasRepository repo;
    private final MeterRegistry metrics;

    public VistaUrgenciasService(VistaUrgenciasRepository repo, MeterRegistry metrics) {
        this.repo = repo;
        this.metrics = metrics;
    }

    public Mono<Void> aplicar(EventoTriaje e) {
        if (e == null || e.eventType() == null || e.pacienteId() == null || e.payload() == null
                || e.payload().nivelNumero() == null) {
            metrics.counter("asistente.eventos", "resultado", "invalido").increment();
            return Mono.empty();
        }
        String id = e.pacienteId().toString();
        int nivel = e.payload().nivelNumero();
        Mono<Void> op = switch (e.eventType()) {
            case "paciente_registrado" -> repo.marcarActivo(nivel, id);
            case "paciente_alta" -> repo.marcarAlta(nivel, id);
            case "paciente_en_consulta", "paciente_escalado" -> Mono.empty(); // no cambian la membresia de activos
            default -> Mono.empty();
        };
        return op.then(e.occurredAt() == null ? Mono.empty() : repo.registrarUltimoEvento(e.occurredAt()))
                .doOnSuccess(v -> metrics.counter("asistente.eventos", "tipo", e.eventType()).increment());
    }

    public Mono<EstadoUrgencias> estado() {
        return repo.consultar();
    }
}
