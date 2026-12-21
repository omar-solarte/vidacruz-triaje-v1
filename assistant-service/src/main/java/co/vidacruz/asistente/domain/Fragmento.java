package co.vidacruz.asistente.domain;

/** Una seccion de un protocolo clinico: unidad de recuperacion y de cita (ADR-004). */
public record Fragmento(String id, String protocolo, String tituloProtocolo, String seccion, String texto) {
}
