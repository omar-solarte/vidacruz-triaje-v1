package co.vidacruz.asistente.application;

import reactor.core.publisher.Mono;

/** Puerto hacia el modelo generativo. En tests se sustituye por un doble. */
public interface LlmGateway {
    Mono<String> generar(String systemPrompt, String userPrompt);
}
