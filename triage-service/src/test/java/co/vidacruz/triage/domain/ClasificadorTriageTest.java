package co.vidacruz.triage.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ClasificadorTriageTest {

    private final ClasificadorTriage clasificador = new ClasificadorTriage();

    private static SignosVitales s(int fc, int pas, int pad, int spo2, double temp, int dolor, int gcs) {
        return new SignosVitales(fc, pas, pad, spo2, temp, dolor, gcs);
    }

    /** Pacientes de ejemplo E1-E6 del enunciado. */
    static Stream<Arguments> ejemplosDelEnunciado() {
        return Stream.of(
                Arguments.of("E1", s(130, 180, 110, 97, 36.8, 8, 15), "Dolor toracico", NivelTriage.CRITICO),
                Arguments.of("E2", s(95, 150, 95, 91, 37.0, 4, 15), "Dificultad para respirar", NivelTriage.URGENTE),
                Arguments.of("E3", s(88, 130, 85, 98, 38.2, 6, 15), "Fiebre", NivelTriage.URGENTE_2),
                Arguments.of("E4", s(72, 120, 80, 99, 36.5, 2, 15), "Herida por cortar", NivelTriage.NO_URGENTE),
                Arguments.of("E5", s(70, 115, 75, 99, 36.4, 0, 15), "Renovación de recetario", NivelTriage.NO_URGENTE_2),
                Arguments.of("E6", s(35, 80, 50, 85, 35.9, 0, 6), "Inconsciente", NivelTriage.CRITICO));
    }

    @ParameterizedTest(name = "{0} -> {3}")
    @MethodSource("ejemplosDelEnunciado")
    void clasificaLosEjemplosDelEnunciado(String id, SignosVitales signos, String queja, NivelTriage esperado) {
        assertThat(clasificador.clasificar(signos, queja)).isEqualTo(esperado);
    }

    /** Valores neutros (nivel 4) salvo el campo bajo prueba: aislamos cada frontera. */
    private static SignosVitales neutro() {
        return s(75, 120, 80, 98, 36.5, 2, 15);
    }

    static Stream<Arguments> fronteras() {
        return Stream.of(
                // FC
                Arguments.of("FC 39", s(39, 120, 80, 98, 36.5, 2, 15), NivelTriage.CRITICO),
                Arguments.of("FC 40", s(40, 120, 80, 98, 36.5, 2, 15), NivelTriage.NO_URGENTE),
                Arguments.of("FC 89", s(89, 120, 80, 98, 36.5, 2, 15), NivelTriage.NO_URGENTE),
                Arguments.of("FC 90", s(90, 120, 80, 98, 36.5, 2, 15), NivelTriage.URGENTE_2),
                Arguments.of("FC 120", s(120, 120, 80, 98, 36.5, 2, 15), NivelTriage.URGENTE_2),
                Arguments.of("FC 121", s(121, 120, 80, 98, 36.5, 2, 15), NivelTriage.CRITICO),
                // SpO2
                Arguments.of("SpO2 89", s(75, 120, 80, 89, 36.5, 2, 15), NivelTriage.CRITICO),
                Arguments.of("SpO2 90", s(75, 120, 80, 90, 36.5, 2, 15), NivelTriage.URGENTE),
                Arguments.of("SpO2 93", s(75, 120, 80, 93, 36.5, 2, 15), NivelTriage.URGENTE),
                Arguments.of("SpO2 94", s(75, 120, 80, 94, 36.5, 2, 15), NivelTriage.NO_URGENTE),
                // Sistolica
                Arguments.of("PAS 89", s(75, 89, 60, 98, 36.5, 2, 15), NivelTriage.CRITICO),
                Arguments.of("PAS 90", s(75, 90, 60, 98, 36.5, 2, 15), NivelTriage.URGENTE),
                Arguments.of("PAS 100", s(75, 100, 60, 98, 36.5, 2, 15), NivelTriage.URGENTE),
                Arguments.of("PAS 101", s(75, 101, 60, 98, 36.5, 2, 15), NivelTriage.NO_URGENTE),
                // Temperatura
                Arguments.of("T 37.9", s(75, 120, 80, 98, 37.9, 2, 15), NivelTriage.NO_URGENTE),
                Arguments.of("T 38.0", s(75, 120, 80, 98, 38.0, 2, 15), NivelTriage.URGENTE_2),
                Arguments.of("T 38.4", s(75, 120, 80, 98, 38.4, 2, 15), NivelTriage.URGENTE_2),
                Arguments.of("T 38.5", s(75, 120, 80, 98, 38.5, 2, 15), NivelTriage.URGENTE),
                // GCS
                Arguments.of("GCS 8", s(75, 120, 80, 98, 36.5, 2, 8), NivelTriage.CRITICO),
                Arguments.of("GCS 9", s(75, 120, 80, 98, 36.5, 2, 9), NivelTriage.URGENTE),
                Arguments.of("GCS 13", s(75, 120, 80, 98, 36.5, 2, 13), NivelTriage.URGENTE),
                Arguments.of("GCS 14", s(75, 120, 80, 98, 36.5, 2, 14), NivelTriage.NO_URGENTE),
                // Dolor
                Arguments.of("Dolor 6", s(75, 120, 80, 98, 36.5, 6, 15), NivelTriage.NO_URGENTE),
                Arguments.of("Dolor 7", s(75, 120, 80, 98, 36.5, 7, 15), NivelTriage.URGENTE_2),
                // Combinacion: gana la mayor gravedad
                Arguments.of("Urgente + urgente_2 -> urgente", s(100, 120, 80, 92, 38.2, 8, 15), NivelTriage.URGENTE),
                Arguments.of("Critico + todo -> critico", s(130, 85, 60, 92, 39.0, 9, 10), NivelTriage.CRITICO));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fronteras")
    void respetaLasFronteras(String caso, SignosVitales signos, NivelTriage esperado) {
        assertThat(clasificador.clasificar(signos, "Herida por cortar")).isEqualTo(esperado);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "documentos", "Recolección de resultados", "  RENOVACIÓN   DE RECETARIO ", "Vacunación", "seguimiento"})
    void quejasAdministrativasConNivel4SonNivel5(String queja) {
        assertThat(clasificador.clasificar(neutro(), queja)).isEqualTo(NivelTriage.NO_URGENTE_2);
    }

    @Test
    void quejaAdministrativaNoDegradaUnPacienteGrave() {
        // Aunque la queja sea "vacunacion", si hay SpO2 91 sigue siendo URGENTE
        assertThat(clasificador.clasificar(s(75, 120, 80, 91, 36.5, 2, 15), "Vacunación")).isEqualTo(NivelTriage.URGENTE);
    }

    @Test
    void quejaQueSoloContieneUnaAdministrativaNoCuentaComoAdministrativa() {
        // Decision A1: igualdad, no "contains" (lado seguro)
        assertThat(clasificador.clasificar(neutro(), "dolor intenso, seguimiento de herida"))
                .isEqualTo(NivelTriage.NO_URGENTE);
    }
}
