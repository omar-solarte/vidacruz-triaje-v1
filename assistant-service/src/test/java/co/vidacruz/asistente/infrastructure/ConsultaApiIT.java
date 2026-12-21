package co.vidacruz.asistente.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

/** RF-04A de punta a punta por HTTP (contexto Spring real, embeddings deterministas y LLM simulado). */
class ConsultaApiIT extends AbstractIT {

    private org.springframework.test.web.reactive.server.WebTestClient.ResponseSpec preguntar(String q) {
        return client.post().uri("/asistente/consulta").bodyValue(Map.of("pregunta", q)).exchange();
    }

    @Test
    void consultaConProtocoloDevuelveRespuestaConFuentes() {
        preguntar("¿Cuáles son las medidas iniciales ante una crisis hipertensiva?")
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.respuesta").isNotEmpty()
                .jsonPath("$.fuentes[0].protocolo").isEqualTo("PROTO-001")
                .jsonPath("$.fuentes[0].seccion").isEqualTo("Medidas iniciales");
        preguntar("¿Cuándo se administra el primer antibiótico en sepsis?")
                .expectStatus().isOk()
                .expectBody().jsonPath("$.fuentes[0].protocolo").isEqualTo("PROTO-002");
    }

    @Test
    void preguntaSinProtocoloResponde200ConAvisoSinContenidoClinico() {
        preguntar("¿Cuál es el tratamiento de primera línea para la diabetes tipo 2?")
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.respuesta").value(r -> assertThat(r.toString()).containsIgnoringCase("no existe un protocolo"))
                .jsonPath("$.fuentes.length()").isEqualTo(0);
        assertThat(llm.llamadas.get()).isZero();
    }

    @Test
    void validacionYSeguridad() {
        preguntar("").expectStatus().isBadRequest();
        preguntar("ab").expectStatus().isBadRequest();
        preguntar("x".repeat(501)).expectStatus().isBadRequest();
        client.post().uri("/asistente/consulta").bodyValue(Map.of()).exchange().expectStatus().isBadRequest();
        webTestClient.post().uri("/asistente/consulta").bodyValue(Map.of("pregunta", "crisis hipertensiva")).exchange()
                .expectStatus().isUnauthorized();
        webTestClient.get().uri("/asistente/estado-urgencias").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void modoDegradadoDevuelve503ClaroYElRestoDelServicioSigueVivo() {
        llm.comportamiento(p -> Mono.error(new IllegalStateException("proveedor caido")));

        preguntar("¿Cuáles son las medidas iniciales ante una crisis hipertensiva?")
                .expectStatus().isEqualTo(503)
                .expectHeader().exists("Retry-After")
                .expectHeader().contentType("application/problem+json")
                .expectBody()
                .jsonPath("$.detail").value(d -> assertThat(d.toString()).contains("modo degradado"))
                .jsonPath("$.respuesta").doesNotExist();

        // La caida del LLM no afecta a la vista de urgencias ni a la readiness del pod
        client.get().uri("/asistente/estado-urgencias").exchange().expectStatus().isOk();
        webTestClient.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
        webTestClient.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
    }

    @Test
    void falloDelProveedorDeEmbeddingsTambienEs503() {
        embeddings.fallar(new IllegalStateException("429"));
        // el vector store del contexto ya pudo indexarse en otra prueba; forzamos el fallo en la consulta
        preguntar("¿Cuáles son las medidas iniciales ante una crisis hipertensiva?").expectStatus().isEqualTo(503);
    }

    @Test
    void exponeMetricasDeNegocio() {
        preguntar("¿Cuándo se administra el primer antibiótico en sepsis?").expectStatus().isOk();
        webTestClient.get().uri("/actuator/prometheus").exchange().expectStatus().isOk()
                .expectBody(String.class).value(t -> {
                    assertThat(t).contains("asistente_llm_latencia_seconds");
                    assertThat(t).contains("asistente_rag_total");
                    assertThat(t).contains("resilience4j_circuitbreaker_state");
                });
    }
}
