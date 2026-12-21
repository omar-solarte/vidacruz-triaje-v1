package co.vidacruz.triage.domain;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

/** RN-02: SLA por nivel (tiempo maximo registro -> consulta). Configurable. */
public final class PoliticaSla {

    public static Map<NivelTriage, Duration> porDefecto() {
        Map<NivelTriage, Duration> m = new EnumMap<>(NivelTriage.class);
        m.put(NivelTriage.CRITICO, Duration.ofMinutes(5));
        m.put(NivelTriage.URGENTE, Duration.ofMinutes(10));
        m.put(NivelTriage.URGENTE_2, Duration.ofMinutes(30));
        m.put(NivelTriage.NO_URGENTE, Duration.ofMinutes(60));
        m.put(NivelTriage.NO_URGENTE_2, Duration.ofMinutes(120));
        return m;
    }

    private final Map<NivelTriage, Duration> sla;

    public PoliticaSla(Map<NivelTriage, Duration> configurado) {
        Map<NivelTriage, Duration> m = porDefecto();
        if (configurado != null) {
            m.putAll(configurado);
        }
        this.sla = m;
    }

    public Duration de(NivelTriage nivel) {
        return sla.get(nivel);
    }

    /** Minutos enteros para exponer en la API (redondeo hacia arriba; minimo 1). */
    public int minutos(NivelTriage nivel) {
        long segundos = de(nivel).toSeconds();
        return (int) Math.max(1, (segundos + 59) / 60);
    }
}
