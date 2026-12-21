package co.vidacruz.triage.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PoliticaSlaTest {

    @Test
    void slaPorDefectoSegunRN02() {
        PoliticaSla p = new PoliticaSla(null);
        assertThat(p.minutos(NivelTriage.CRITICO)).isEqualTo(5);
        assertThat(p.minutos(NivelTriage.URGENTE)).isEqualTo(10);
        assertThat(p.minutos(NivelTriage.URGENTE_2)).isEqualTo(30);
        assertThat(p.minutos(NivelTriage.NO_URGENTE)).isEqualTo(60);
        assertThat(p.minutos(NivelTriage.NO_URGENTE_2)).isEqualTo(120);
    }

    @Test
    void sePuedeSobrescribirPorConfiguracion() {
        PoliticaSla p = new PoliticaSla(Map.of(NivelTriage.CRITICO, Duration.ofSeconds(2)));
        assertThat(p.de(NivelTriage.CRITICO)).isEqualTo(Duration.ofSeconds(2));
        assertThat(p.minutos(NivelTriage.CRITICO)).isEqualTo(1); // nunca 0 en la API
        assertThat(p.minutos(NivelTriage.URGENTE)).isEqualTo(10); // el resto conserva el default
    }
}
