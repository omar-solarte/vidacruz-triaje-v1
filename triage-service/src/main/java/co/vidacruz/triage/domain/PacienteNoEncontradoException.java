package co.vidacruz.triage.domain;

import java.util.UUID;

public class PacienteNoEncontradoException extends RuntimeException {
    public PacienteNoEncontradoException(UUID id) {
        super("No existe el paciente con id " + id);
    }
}
