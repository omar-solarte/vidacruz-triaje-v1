package co.vidacruz.alertas.application;

import reactor.core.publisher.Mono;

/** Puerto de salida: cada canal (webhook, SSE, log, mañana SMS/ACS) es un adaptador. */
public interface AlertChannel {
    String nombre();

    Mono<Void> enviar(Alerta alerta);
}
