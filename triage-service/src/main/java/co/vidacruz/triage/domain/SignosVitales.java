package co.vidacruz.triage.domain;

/** Signos vitales ya validados por la capa de entrada. */
public record SignosVitales(
        int frecuenciaCardiaca,
        int presionSistolica,
        int presionDiastolica,
        int spo2,
        double temperatura,
        int dolor,
        int gcs) {
}
