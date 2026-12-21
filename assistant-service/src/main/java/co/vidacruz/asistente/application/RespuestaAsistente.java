package co.vidacruz.asistente.application;

import co.vidacruz.asistente.domain.Fuente;
import java.util.List;

public record RespuestaAsistente(String respuesta, List<Fuente> fuentes) {

    public static final String SIN_PROTOCOLO =
            "No existe un protocolo disponible en el corpus oficial para responder a esta pregunta.";

    public static RespuestaAsistente sinProtocolo() {
        return new RespuestaAsistente(SIN_PROTOCOLO, List.of());
    }
}
