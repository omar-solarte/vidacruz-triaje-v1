package co.vidacruz.asistente.application;

/** El proveedor de IA no esta disponible (error, timeout o circuito abierto). Se traduce a 503. */
public class LlmNoDisponibleException extends RuntimeException {
    public LlmNoDisponibleException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }
}
