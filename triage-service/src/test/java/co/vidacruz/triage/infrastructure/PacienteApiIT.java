package co.vidacruz.triage.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import java.io.InputStream;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

class PacienteApiIT extends AbstractIT {

    // ---- RF-01: clasificacion de E1-E6 de punta a punta ----

    @Test
    void registraYClasificaLosSeisEjemplosDelEnunciado() {
        verificar(pacienteJson(130, 180, 110, 97, 36.8, 8, 15, "Dolor torácico"), "CRITICO", 1, 5);
        verificar(pacienteJson(95, 150, 95, 91, 37.0, 4, 15, "Dificultad para respirar"), "URGENTE", 2, 10);
        verificar(pacienteJson(88, 130, 85, 98, 38.2, 6, 15, "Fiebre"), "URGENTE_2", 3, 30);
        verificar(pacienteJson(72, 120, 80, 99, 36.5, 2, 15, "Herida por cortar"), "NO_URGENTE", 4, 60);
        verificar(pacienteJson(70, 115, 75, 99, 36.4, 0, 15, "Renovación de recetario"), "NO_URGENTE_2", 5, 1);
        verificar(pacienteJson(35, 80, 50, 85, 35.9, 0, 6, "Inconsciente"), "CRITICO", 1, 5);
    }

    private void verificar(Map<String, Object> body, String nivel, int numero, int sla) {
        client.post().uri("/triage/pacientes").bodyValue(body).exchange()
                .expectStatus().isCreated()
                .expectHeader().exists("Location")
                .expectBody()
                .jsonPath("$.id").isNotEmpty()
                .jsonPath("$.nivel").isEqualTo(nivel)
                .jsonPath("$.nivelNumero").isEqualTo(numero)
                .jsonPath("$.slaMinutos").isEqualTo(sla) // NO_URGENTE_2 = PT2S en el perfil de prueba => 1 min
                .jsonPath("$.estado").isEqualTo("REGISTRADO")
                .jsonPath("$.fechaRegistro").isNotEmpty();
    }

    // ---- Validaciones ----

    @Test
    void valorFueraDeRangoDevuelve400IndicandoElCampo() {
        Map<String, Object> body = new HashMap<>(pacienteJson(75, 120, 80, 101, 36.5, 2, 15, "Fiebre"));
        client.post().uri("/triage/pacientes").bodyValue(body).exchange()
                .expectStatus().isBadRequest()
                .expectHeader().contentType("application/problem+json")
                .expectBody()
                .jsonPath("$.detail").value(d -> assertThat(d.toString()).contains("spo2"))
                .jsonPath("$.errores[0].campo").isEqualTo("spo2");
    }

    @Test
    void diastolicaMayorOIgualQueSistolicaEsInvalida() {
        client.post().uri("/triage/pacientes")
                .bodyValue(pacienteJson(75, 100, 100, 98, 36.5, 2, 15, "Fiebre")).exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.detail").value(d -> assertThat(d.toString()).contains("presionDiastolica"));
    }

    @Test
    void nombreCortoEdadYTemperaturaFueraDeRango() {
        Map<String, Object> body = new HashMap<>(pacienteJson(75, 120, 80, 98, 45.0, 2, 15, "Fiebre"));
        body.put("nombreCompleto", "Al");
        body.put("edad", 121);
        client.post().uri("/triage/pacientes").bodyValue(body).exchange()
                .expectStatus().isBadRequest()
                .expectBody().jsonPath("$.errores.length()").isEqualTo(3);
    }

    @Test
    void camposFaltantesYJsonMalformadoDevuelven400() {
        client.post().uri("/triage/pacientes").bodyValue(Map.of("nombreCompleto", "Ana Perez")).exchange()
                .expectStatus().isBadRequest();
        client.post().uri("/triage/pacientes").header("Content-Type", "application/json").bodyValue("{no es json").exchange()
                .expectStatus().isBadRequest();
    }

    // ---- Seguridad ----

    @Test
    void sinApiKeyOConApiKeyInvalidaDevuelve401() {
        webTestClient.get().uri("/triage/pacientes/" + UUID.randomUUID()).exchange().expectStatus().isUnauthorized();
        webTestClient.get().uri("/triage/pacientes/" + UUID.randomUUID()).header("X-API-Key", "mala").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().contentType("application/problem+json");
    }

    @Test
    void probesDeSaludSonPublicas() {
        webTestClient.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
        webTestClient.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
    }

    // ---- RF-02: estados ----

    @Test
    void flujoCompletoRegistradoConsultaAltaConAuditoriaYEventos() {
        UUID id = registrar(pacienteJson(72, 120, 80, 99, 36.5, 2, 15, "Herida por cortar"));

        patch(id, "EN_CONSULTA").expectStatus().isOk()
                .expectBody().jsonPath("$.estado").isEqualTo("EN_CONSULTA")
                .jsonPath("$.fechaPrimeraConsulta").isNotEmpty()
                .jsonPath("$.escalado").isEqualTo(false);
        patch(id, "ALTA").expectStatus().isOk().expectBody().jsonPath("$.estado").isEqualTo("ALTA");

        client.get().uri("/triage/pacientes/{id}", id).exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.estado").isEqualTo("ALTA")
                .jsonPath("$.nombreCompleto").isEqualTo("Paciente de Prueba")
                .jsonPath("$.tiempoEnEstadoActualSegundos").isNumber();

        // RN-04: auditoria completa y ordenada
        client.get().uri("/triage/pacientes/{id}/auditoria", id).exchange().expectStatus().isOk()
                .expectBody()
                .jsonPath("$.length()").isEqualTo(3)
                .jsonPath("$[0].tipoEvento").isEqualTo("REGISTRO")
                .jsonPath("$[0].estadoAnterior").isEmpty()
                .jsonPath("$[0].estadoNuevo").isEqualTo("REGISTRADO")
                .jsonPath("$[1].tipoEvento").isEqualTo("ENTRADA_CONSULTA")
                .jsonPath("$[1].estadoAnterior").isEqualTo("REGISTRADO")
                .jsonPath("$[1].estadoNuevo").isEqualTo("EN_CONSULTA")
                .jsonPath("$[2].tipoEvento").isEqualTo("ALTA")
                .jsonPath("$[2].timestamp").isNotEmpty();

        // Eventos en Kafka, en orden, y conformes al contrato (JSON Schema)
        List<JsonNode> eventos = eventosKafka(id, 3, Duration.ofSeconds(20));
        assertThat(eventos).extracting(e -> e.get("eventType").asText())
                .containsExactly("paciente_registrado", "paciente_en_consulta", "paciente_alta");
        assertThat(eventos).extracting(e -> e.get("version").asLong()).containsExactly(1L, 2L, 3L);
        JsonSchema schema = esquema();
        eventos.forEach(e -> assertThat(schema.validate(e)).as(e.toString()).isEmpty());
        // Minimizacion de datos: el evento no lleva nombre ni signos vitales
        eventos.forEach(e -> assertThat(e.toString()).doesNotContain("Paciente de Prueba").doesNotContain("frecuencia"));
    }

    @Test
    void altaDirectaEsValida() {
        UUID id = registrar(pacienteJson(72, 120, 80, 99, 36.5, 2, 15, "Herida por cortar"));
        patch(id, "ALTA").expectStatus().isOk();
    }

    @Test
    void transicionesInvalidasDevuelven409ConMensajeDescriptivo() {
        UUID id = registrar(pacienteJson(72, 120, 80, 99, 36.5, 2, 15, "Herida por cortar"));
        patch(id, "ALTA").expectStatus().isOk();

        patch(id, "EN_CONSULTA").expectStatus().isEqualTo(409)
                .expectBody().jsonPath("$.detail").value(d -> assertThat(d.toString()).contains("ALTA -> EN_CONSULTA"));
        patch(id, "REGISTRADO").expectStatus().isEqualTo(409);

        UUID otro = registrar(pacienteJson(72, 120, 80, 99, 36.5, 2, 15, "Herida por cortar"));
        patch(otro, "EN_CONSULTA").expectStatus().isOk();
        patch(otro, "REGISTRADO").expectStatus().isEqualTo(409);
        patch(otro, "EN_CONSULTA").expectStatus().isEqualTo(409);
    }

    @Test
    void estadoInexistenteEs400YPacienteInexistenteEs404() {
        UUID id = registrar(pacienteJson(72, 120, 80, 99, 36.5, 2, 15, "Herida por cortar"));
        client.patch().uri("/triage/pacientes/{id}/estado", id).bodyValue(Map.of("estado", "VOLANDO")).exchange()
                .expectStatus().isBadRequest();
        client.patch().uri("/triage/pacientes/{id}/estado", id).bodyValue(Map.of()).exchange()
                .expectStatus().isBadRequest();
        patch(UUID.randomUUID(), "ALTA").expectStatus().isNotFound();
        client.get().uri("/triage/pacientes/{id}", UUID.randomUUID()).exchange().expectStatus().isNotFound();
        client.get().uri("/triage/pacientes/no-es-uuid").exchange().expectStatus().isBadRequest();
    }

    // ---- RN-04: la auditoria no se puede borrar ni por API ni por SQL de la aplicacion ----

    @Test
    void noExisteEndpointDeBorradoDeAuditoria() {
        UUID id = registrar(pacienteJson(72, 120, 80, 99, 36.5, 2, 15, "Herida por cortar"));
        client.delete().uri("/triage/pacientes/{id}/auditoria", id).exchange().expectStatus().is4xxClientError();
        client.delete().uri("/triage/pacientes/{id}", id).exchange().expectStatus().is4xxClientError();
    }

    @Test
    void laBaseDeDatosRechazaUpdateYDeleteSobreLaAuditoria() {
        UUID id = registrar(pacienteJson(72, 120, 80, 99, 36.5, 2, 15, "Herida por cortar"));
        assertThatThrownBy(() -> db.sql("DELETE FROM auditoria_clinica WHERE paciente_id = :id").bind("id", id)
                .fetch().rowsUpdated().block())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> db.sql("UPDATE auditoria_clinica SET estado_nuevo = 'ALTA' WHERE paciente_id = :id")
                .bind("id", id).fetch().rowsUpdated().block())
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> db.sql("TRUNCATE auditoria_clinica").fetch().rowsUpdated().block())
                .hasMessageContaining("append-only");
    }

    private WebTestClient.ResponseSpec patch(UUID id, String estado) {
        return client.patch().uri("/triage/pacientes/{id}/estado", id).bodyValue(Map.of("estado", estado)).exchange();
    }

    private JsonSchema esquema() {
        try (InputStream in = getClass().getResourceAsStream("/evento-triaje.schema.json")) {
            return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(in);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
