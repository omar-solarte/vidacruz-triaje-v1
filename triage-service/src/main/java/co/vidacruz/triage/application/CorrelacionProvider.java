package co.vidacruz.triage.application;

/** Entrega el correlationId (traceId actual, o uno nuevo si no hay traza). */
public interface CorrelacionProvider {
    String actual();
}
