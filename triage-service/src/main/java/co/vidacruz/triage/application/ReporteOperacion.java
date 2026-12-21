package co.vidacruz.triage.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ReporteOperacion(Instant desde, Instant hasta, List<Hora> horas) {

    public record Hora(
            Instant hora,
            long totalRegistrados,
            Map<String, Long> porNivel,
            Double esperaPromedioMin,
            Double esperaP95Min) {
    }
}
