package co.vidacruz.triage.application;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Envelope del evento publicado en triaje.eventos (ver docs/contracts/evento-triaje.schema.json). */
public record EventoTriaje(
        UUID eventId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        String correlationId,
        UUID pacienteId,
        long version,
        Map<String, Object> payload) {
}
