package co.vidacruz.asistente.application;

import java.util.List;
import reactor.core.publisher.Mono;

/** Puerto de recuperacion. Devuelve solo fragmentos que superan el umbral de similitud, ordenados. */
public interface ProtocoloRetriever {
    Mono<List<FragmentoRecuperado>> recuperar(String pregunta);
}
