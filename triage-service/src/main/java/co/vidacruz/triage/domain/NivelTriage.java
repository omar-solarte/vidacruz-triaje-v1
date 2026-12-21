package co.vidacruz.triage.domain;

/** Niveles de triaje (RN-01). El numero 1 es el de mayor gravedad. */
public enum NivelTriage {
    CRITICO(1),
    URGENTE(2),
    URGENTE_2(3),
    NO_URGENTE(4),
    NO_URGENTE_2(5);

    private final int numero;

    NivelTriage(int numero) {
        this.numero = numero;
    }

    public int numero() {
        return numero;
    }

    public static NivelTriage deNumero(int numero) {
        for (NivelTriage n : values()) {
            if (n.numero == numero) {
                return n;
            }
        }
        throw new IllegalArgumentException("Nivel de triaje inexistente: " + numero);
    }
}
