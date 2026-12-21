package co.vidacruz.triage.application;

import java.time.Duration;
import java.time.Instant;
import reactor.core.publisher.Mono;

public class ReporteService {

    public static final Duration RANGO_MAXIMO = Duration.ofDays(31);

    private final ReporteRepository repo;

    public ReporteService(ReporteRepository repo) {
        this.repo = repo;
    }

    public Mono<ReporteOperacion> operacion(Instant desde, Instant hasta) {
        if (!desde.isBefore(hasta)) {
            return Mono.error(new IllegalArgumentException("'desde' debe ser anterior a 'hasta'"));
        }
        if (Duration.between(desde, hasta).compareTo(RANGO_MAXIMO) > 0) {
            return Mono.error(new IllegalArgumentException("El rango maximo permitido es de 31 dias"));
        }
        return repo.operacionPorHora(desde, hasta);
    }
}
