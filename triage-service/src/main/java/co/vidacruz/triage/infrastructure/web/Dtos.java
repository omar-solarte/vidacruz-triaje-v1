package co.vidacruz.triage.infrastructure.web;

import co.vidacruz.triage.application.AuditoriaEntrada;
import co.vidacruz.triage.domain.EstadoClinico;
import co.vidacruz.triage.domain.Paciente;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

public final class Dtos {
    private Dtos() {
    }

    public record CambiarEstadoRequest(@NotNull(message = "estado es obligatorio (REGISTRADO, EN_CONSULTA o ALTA)") EstadoClinico estado) {
    }

    /** Respuesta de POST /triage/pacientes (RF-01). */
    public record RegistroResponse(UUID id, String nivel, int nivelNumero, int slaMinutos, String estado,
                                   Instant fechaRegistro) {
        public static RegistroResponse de(Paciente p) {
            return new RegistroResponse(p.id(), p.nivel().name(), p.nivel().numero(), p.slaMinutos(),
                    p.estado().name(), p.fechaRegistro());
        }
    }

    /** Respuesta de GET/PATCH (RF-02): datos completos, flags y tiempo en el estado actual. */
    public record PacienteResponse(
            UUID id, String nombreCompleto, int edad, SignosDto signosVitales, String quejaPrincipal,
            String nivel, int nivelNumero, int slaMinutos, String estado, boolean escalado,
            Instant fechaRegistro, Instant slaVenceEn, Instant fechaPrimeraConsulta, Instant fechaEscalamiento,
            Instant fechaAlta, Instant fechaEstadoActual, long tiempoEnEstadoActualSegundos) {

        public static PacienteResponse de(Paciente p, Instant ahora) {
            long segundos = p.estado() == EstadoClinico.ALTA
                    ? 0 : Math.max(0, Duration.between(p.fechaEstadoActual(), ahora).toSeconds());
            return new PacienteResponse(p.id(), p.nombreCompleto(), p.edad(),
                    new SignosDto(p.signos().frecuenciaCardiaca(), p.signos().presionSistolica(),
                            p.signos().presionDiastolica(), p.signos().spo2(), p.signos().temperatura(),
                            p.signos().dolor(), p.signos().gcs()),
                    p.quejaPrincipal(), p.nivel().name(), p.nivel().numero(), p.slaMinutos(), p.estado().name(),
                    p.escalado(), p.fechaRegistro(), p.slaVenceEn(), p.fechaPrimeraConsulta(),
                    p.fechaEscalamiento(), p.fechaAlta(), p.fechaEstadoActual(), segundos);
        }
    }

    public record SignosDto(int frecuenciaCardiaca, int presionSistolica, int presionDiastolica, int spo2,
                            double temperatura, int dolor, int gcs) {
    }

    public record AuditoriaResponse(UUID pacienteId, String tipoEvento, String estadoAnterior, String estadoNuevo,
                                    Instant timestamp) {
        public static AuditoriaResponse de(AuditoriaEntrada a) {
            return new AuditoriaResponse(a.pacienteId(), a.tipoEvento().name(),
                    a.estadoAnterior() == null ? null : a.estadoAnterior().name(), a.estadoNuevo().name(),
                    a.ocurridoEn());
        }
    }
}
