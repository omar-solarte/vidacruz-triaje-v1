package co.vidacruz.alertas.application;

import java.time.Instant;
import java.util.UUID;

/** Alerta para el equipo medico. Sin nombre ni signos vitales (minimizacion de datos, ADR-006). */
public record Alerta(UUID alertaId, UUID pacienteId, String nivel, int nivelNumero, int slaMinutos,
                     Double minutosEnEspera, String mensaje, Instant ocurridoEn, String correlationId) {
}
