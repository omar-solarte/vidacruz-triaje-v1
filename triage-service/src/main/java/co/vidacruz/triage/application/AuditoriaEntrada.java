package co.vidacruz.triage.application;

import co.vidacruz.triage.domain.EstadoClinico;
import co.vidacruz.triage.domain.TipoEvento;
import java.time.Instant;
import java.util.UUID;

/** Entrada de auditoria clinica (RN-04). */
public record AuditoriaEntrada(
        UUID pacienteId,
        TipoEvento tipoEvento,
        EstadoClinico estadoAnterior,
        EstadoClinico estadoNuevo,
        Instant ocurridoEn) {
}
