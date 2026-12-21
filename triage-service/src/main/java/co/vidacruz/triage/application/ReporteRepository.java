package co.vidacruz.triage.application;

import java.time.Instant;
import reactor.core.publisher.Mono;

public interface ReporteRepository {
    Mono<ReporteOperacion> operacionPorHora(Instant desde, Instant hasta);
}
