package co.vidacruz.alertas.infrastructure.channel;

import co.vidacruz.alertas.application.AlertChannel;
import co.vidacruz.alertas.application.Alerta;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Difusion en tiempo real para pantallas de sala. Backpressure: directBestEffort descarta para suscriptores lentos
 * en lugar de acumular memoria; el productor (consumidor Kafka) nunca se bloquea por un cliente SSE lento.
 */
@Component
public class SseChannel implements AlertChannel {

    private static final int RECIENTES = 50;

    private final Sinks.Many<Alerta> sink = Sinks.many().multicast().directBestEffort();
    private final ConcurrentLinkedDeque<Alerta> recientes = new ConcurrentLinkedDeque<>();

    @Override
    public String nombre() {
        return "sse";
    }

    @Override
    public Mono<Void> enviar(Alerta a) {
        return Mono.fromRunnable(() -> {
            recientes.addFirst(a);
            while (recientes.size() > RECIENTES) {
                recientes.pollLast();
            }
            sink.emitNext(a, Sinks.EmitFailureHandler.busyLooping(java.time.Duration.ofMillis(50)));
        });
    }

    public Flux<Alerta> stream() {
        return sink.asFlux().onBackpressureDrop();
    }

    public List<Alerta> recientes() {
        return new ArrayList<>(recientes);
    }
}
