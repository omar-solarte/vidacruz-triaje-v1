package co.vidacruz.triage.domain;

import java.util.EnumSet;
import java.util.Set;

/** Estados clinicos y maquina de transiciones validas (RF-02). */
public enum EstadoClinico {
    REGISTRADO,
    EN_CONSULTA,
    ALTA;

    public Set<EstadoClinico> transicionesValidas() {
        return switch (this) {
            case REGISTRADO -> EnumSet.of(EN_CONSULTA, ALTA);
            case EN_CONSULTA -> EnumSet.of(ALTA);
            case ALTA -> EnumSet.noneOf(EstadoClinico.class);
        };
    }

    public boolean puedePasarA(EstadoClinico destino) {
        return transicionesValidas().contains(destino);
    }
}
