package co.vidacruz.asistente.application;

import java.time.Instant;
import java.util.Map;

public record EstadoUrgencias(long totalActivos, Map<String, Long> porNivel, Instant actualizadoEn) {
}
