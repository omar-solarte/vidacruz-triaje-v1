package co.vidacruz.asistente.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.UUID;

/** Vista que este servicio tiene del contrato triaje.eventos (lector tolerante, ADR-002). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EventoTriaje(UUID eventId, String eventType, Instant occurredAt, UUID pacienteId, Long version,
                           Payload payload) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Payload(String nivel, Integer nivelNumero, String estadoNuevo) {
    }
}
