package co.vidacruz.triage.domain;

/** Tipos de evento de auditoria y su nombre en el topic Kafka. */
public enum TipoEvento {
    REGISTRO("paciente_registrado"),
    ENTRADA_CONSULTA("paciente_en_consulta"),
    ESCALAMIENTO("paciente_escalado"),
    ALTA("paciente_alta");

    private final String nombreEvento;

    TipoEvento(String nombreEvento) {
        this.nombreEvento = nombreEvento;
    }

    public String nombreEvento() {
        return nombreEvento;
    }

    public static TipoEvento paraTransicion(EstadoClinico destino) {
        return switch (destino) {
            case EN_CONSULTA -> ENTRADA_CONSULTA;
            case ALTA -> ALTA;
            case REGISTRADO -> REGISTRO;
        };
    }
}
