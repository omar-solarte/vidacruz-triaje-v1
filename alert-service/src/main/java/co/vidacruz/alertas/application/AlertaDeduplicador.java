package co.vidacruz.alertas.application;

import java.util.UUID;
import reactor.core.publisher.Mono;

public interface AlertaDeduplicador {
    /** true si es la primera vez que se ve este eventId (lo reserva atomicamente). */
    Mono<Boolean> reservar(UUID eventId);
}
