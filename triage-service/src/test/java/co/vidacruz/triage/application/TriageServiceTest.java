package co.vidacruz.triage.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import co.vidacruz.triage.domain.ClasificadorTriage;
import co.vidacruz.triage.domain.EstadoClinico;
import co.vidacruz.triage.domain.NivelTriage;
import co.vidacruz.triage.domain.Paciente;
import co.vidacruz.triage.domain.PacienteNoEncontradoException;
import co.vidacruz.triage.domain.PoliticaSla;
import co.vidacruz.triage.domain.SignosVitales;
import co.vidacruz.triage.domain.TransicionInvalidaException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

/** Pruebas de orquestacion con puertos simulados: transiciones y errores sin tocar la BD. */
class TriageServiceTest {

    private final PacienteRepository pacientes = mock(PacienteRepository.class);
    private final AuditoriaRepository auditoria = mock(AuditoriaRepository.class);
    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-29T10:00:00Z"), ZoneOffset.UTC);
    private TriageService service;

    @BeforeEach
    void setUp() {
        TransactionalOperator tx = mock(TransactionalOperator.class);
        when(tx.transactional(any(Mono.class))).thenAnswer(i -> i.getArgument(0));
        when(auditoria.registrar(any())).thenReturn(Mono.empty());
        when(outbox.guardar(any())).thenReturn(Mono.empty());
        service = new TriageService(pacientes, auditoria, outbox, new ClasificadorTriage(), new PoliticaSla(null), tx,
                () -> "corr-1", new SimpleMeterRegistry(), clock);
    }

    private Paciente paciente(UUID id, EstadoClinico estado) {
        Instant t = clock.instant();
        return new Paciente(id, "Ana Perez", 40, new SignosVitales(80, 120, 80, 98, 36.5, 2, 15), "Fiebre",
                NivelTriage.NO_URGENTE, 60, estado, false, t, t.plusSeconds(3600), null, null, null, t, 2);
    }

    @Test
    void altaNoPuedeVolverAConsultaYNoSeEscribeNada() {
        UUID id = UUID.randomUUID();
        when(pacientes.buscarPorId(id)).thenReturn(Mono.just(paciente(id, EstadoClinico.ALTA)));

        StepVerifier.create(service.cambiarEstado(id, EstadoClinico.EN_CONSULTA))
                .expectErrorSatisfies(e -> assertThat(e)
                        .isInstanceOf(TransicionInvalidaException.class)
                        .hasMessageContaining("ALTA -> EN_CONSULTA"))
                .verify();

        verify(pacientes, never()).cambiarEstado(any(), any(), any(), any());
        verify(auditoria, never()).registrar(any());
        verify(outbox, never()).guardar(any());
    }

    @Test
    void transicionValidaAuditaYPublicaEnLaMismaOperacion() {
        UUID id = UUID.randomUUID();
        when(pacientes.buscarPorId(id)).thenReturn(Mono.just(paciente(id, EstadoClinico.REGISTRADO)));
        when(pacientes.cambiarEstado(any(), any(), any(), any()))
                .thenReturn(Mono.just(paciente(id, EstadoClinico.EN_CONSULTA)));

        StepVerifier.create(service.cambiarEstado(id, EstadoClinico.EN_CONSULTA))
                .assertNext(p -> assertThat(p.estado()).isEqualTo(EstadoClinico.EN_CONSULTA))
                .verifyComplete();

        verify(auditoria).registrar(any());
        verify(outbox).guardar(org.mockito.ArgumentMatchers.argThat(e -> e.eventType().equals("paciente_en_consulta")));
    }

    @Test
    void cambioConcurrenteSeReportaComoConflicto() {
        UUID id = UUID.randomUUID();
        when(pacientes.buscarPorId(id))
                .thenReturn(Mono.just(paciente(id, EstadoClinico.REGISTRADO)))              // lectura inicial
                .thenReturn(Mono.just(paciente(id, EstadoClinico.ALTA)));                   // relectura tras 0 filas
        when(pacientes.cambiarEstado(any(), any(), any(), any())).thenReturn(Mono.empty()); // otro actor gano

        StepVerifier.create(service.cambiarEstado(id, EstadoClinico.EN_CONSULTA))
                .expectError(TransicionInvalidaException.class)
                .verify();
        verify(outbox, never()).guardar(any());
    }

    @Test
    void pacienteInexistenteEsNoEncontrado() {
        UUID id = UUID.randomUUID();
        when(pacientes.buscarPorId(id)).thenReturn(Mono.empty());
        StepVerifier.create(service.cambiarEstado(id, EstadoClinico.ALTA))
                .expectError(PacienteNoEncontradoException.class).verify();
    }

    @Test
    void escalarSinFilasAfectadasEsNoOpIdempotente() {
        UUID id = UUID.randomUUID();
        when(pacientes.escalar(any(), any())).thenReturn(Mono.empty()); // ya escalado / en consulta / alta

        StepVerifier.create(service.escalar(id, clock.instant())).verifyComplete();

        verify(auditoria, never()).registrar(any());
        verify(outbox, never()).guardar(any());
    }
}
