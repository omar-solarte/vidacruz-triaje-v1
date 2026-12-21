package co.vidacruz.triage.domain;

import java.text.Normalizer;
import java.util.Set;

/**
 * Reglas RN-01. Dominio puro: sin Spring, sin I/O.
 * Se evalua de mayor a menor gravedad; el primer nivel que se cumple determina la clasificacion.
 */
public final class ClasificadorTriage {

    /** Lista de quejas administrativas (nivel 5), normalizadas. */
    public static final Set<String> QUEJAS_ADMINISTRATIVAS = Set.of(
            "documentos",
            "recoleccion de resultados",
            "renovacion de recetario",
            "vacunacion",
            "seguimiento");

    public NivelTriage clasificar(SignosVitales s, String quejaPrincipal) {
        if (esCritico(s)) {
            return NivelTriage.CRITICO;
        }
        if (esUrgente(s)) {
            return NivelTriage.URGENTE;
        }
        if (esUrgente2(s)) {
            return NivelTriage.URGENTE_2;
        }
        return esQuejaAdministrativa(quejaPrincipal) ? NivelTriage.NO_URGENTE_2 : NivelTriage.NO_URGENTE;
    }

    private boolean esCritico(SignosVitales s) {
        return s.frecuenciaCardiaca() < 40 || s.frecuenciaCardiaca() > 120
                || s.spo2() < 90
                || s.presionSistolica() < 90
                || s.gcs() <= 8;
    }

    private boolean esUrgente(SignosVitales s) {
        return (s.spo2() >= 90 && s.spo2() <= 93)
                || (s.presionSistolica() >= 90 && s.presionSistolica() <= 100)
                || s.temperatura() >= 38.5
                || (s.gcs() >= 9 && s.gcs() <= 13);
    }

    private boolean esUrgente2(SignosVitales s) {
        return (s.frecuenciaCardiaca() >= 90 && s.frecuenciaCardiaca() <= 120)
                || (s.temperatura() >= 38.0 && s.temperatura() < 38.5)
                || s.dolor() >= 7;
    }

    /**
     * Igualdad (no "contains") tras normalizar: ante la duda se clasifica como nivel 4, el lado seguro.
     * Ver docs/00-analisis-y-supuestos.md (A1).
     */
    public boolean esQuejaAdministrativa(String queja) {
        return queja != null && QUEJAS_ADMINISTRATIVAS.contains(normalizar(queja));
    }

    static String normalizar(String texto) {
        String sinTildes = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return sinTildes.toLowerCase(java.util.Locale.ROOT).trim().replaceAll("\\s+", " ");
    }
}
