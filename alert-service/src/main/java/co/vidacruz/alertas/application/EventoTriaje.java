package co.vidacruz.alertas.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.UUID;

/** Vista propia del contrato triaje.eventos (lector tolerante, ADR-002). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EventoTriaje(UUID eventId, String eventType, Instant occurredAt, String correlationId, UUID pacienteId,
                           Payload payload) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Payload(String nivel, Integer nivelNumero, Integer slaMinutos, Double minutosEnEspera) {
    }
}
