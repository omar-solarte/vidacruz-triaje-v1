package co.vidacruz.triage.domain;

import java.time.Instant;
import java.util.UUID;

/** Agregado Paciente (vista de lectura del registro persistido). */
public record Paciente(
        UUID id,
        String nombreCompleto,
        int edad,
        SignosVitales signos,
        String quejaPrincipal,
        NivelTriage nivel,
        int slaMinutos,
        EstadoClinico estado,
        boolean escalado,
        Instant fechaRegistro,
        Instant slaVenceEn,
        Instant fechaPrimeraConsulta,
        Instant fechaEscalamiento,
        Instant fechaAlta,
        Instant fechaEstadoActual,
        long version) {
}
