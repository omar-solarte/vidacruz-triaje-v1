package co.vidacruz.alertas.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class AlertaServiceTest {

    static class CanalGrabador implements AlertChannel {
        final String nombre;
        final List<Alerta> recibidas = new ArrayList<>();
        boolean falla;

        CanalGrabador(String nombre) {
            this.nombre = nombre;
        }

        @Override
        public String nombre() {
            return nombre;
        }

        @Override
        public Mono<Void> enviar(Alerta a) {
            if (falla) {
                return Mono.error(new IllegalStateException("canal caido"));
            }
            recibidas.add(a);
            return Mono.empty();
        }
    }

    CanalGrabador sse = new CanalGrabador("sse");
    CanalGrabador webhook = new CanalGrabador("webhook");
    final Set<UUID> vistos = new HashSet<>();
    SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    AlertaService service;

    @BeforeEach
    void setUp() {
        service = new AlertaService(List.of(sse, webhook), id -> Mono.just(vistos.add(id)), metrics);
    }

    private EventoTriaje evento(String tipo, UUID eventId) {
        return new EventoTriaje(eventId, tipo, Instant.parse("2026-10-29T14:00:00Z"), "corr", UUID.randomUUID(),
                new EventoTriaje.Payload("CRITICO", 1, 5, 7.25));
    }

    @Test
    void escalamientoSeEntregaATodosLosCanalesSinDatosPersonales() {
        StepVerifier.create(service.procesar(evento("paciente_escalado", UUID.randomUUID()))).verifyComplete();

        assertThat(sse.recibidas).hasSize(1);
        assertThat(webhook.recibidas).hasSize(1);
        Alerta a = sse.recibidas.get(0);
        assertThat(a.mensaje()).contains("CRITICO").contains("SLA de 5 min").contains("7.3 min").contains(a.pacienteId().toString());
        assertThat(a.mensaje()).doesNotContainIgnoringCase("nombre");
    }

    @Test
    void otrosTiposDeEventoNoGeneranAlerta() {
        for (String tipo : List.of("paciente_registrado", "paciente_en_consulta", "paciente_alta")) {
            StepVerifier.create(service.procesar(evento(tipo, UUID.randomUUID()))).verifyComplete();
        }
        assertThat(sse.recibidas).isEmpty();
        assertThat(webhook.recibidas).isEmpty();
    }

    @Test
    void entregaDuplicadaDeKafkaNoRepiteLaAlerta() {
        UUID id = UUID.randomUUID();
        StepVerifier.create(service.procesar(evento("paciente_escalado", id))).verifyComplete();
        StepVerifier.create(service.procesar(evento("paciente_escalado", id))).verifyComplete();
        assertThat(sse.recibidas).hasSize(1);
        assertThat(webhook.recibidas).hasSize(1);
        assertThat(metrics.counter("alertas.duplicadas").count()).isEqualTo(1.0);
    }

    @Test
    void unCanalCaidoNoImpideLosDemasNiPropagaError() {
        webhook.falla = true;
        StepVerifier.create(service.procesar(evento("paciente_escalado", UUID.randomUUID()))).verifyComplete();
        assertThat(sse.recibidas).hasSize(1);
        assertThat(metrics.counter("alertas.entregadas", "canal", "webhook", "resultado", "fallida").count()).isEqualTo(1.0);
        assertThat(metrics.counter("alertas.entregadas", "canal", "sse", "resultado", "ok").count()).isEqualTo(1.0);
    }

    @Test
    void eventosInvalidosSeIgnoran() {
        StepVerifier.create(service.procesar(null)).verifyComplete();
        StepVerifier.create(service.procesar(new EventoTriaje(null, "paciente_escalado", null, null, null, null))).verifyComplete();
        assertThat(sse.recibidas).isEmpty();
    }
}
