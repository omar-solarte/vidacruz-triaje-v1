package co.vidacruz.alertas.infrastructure.channel;

import co.vidacruz.alertas.application.AlertChannel;
import co.vidacruz.alertas.application.Alerta;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Canal de respaldo siempre activo: deja la alerta en el log estructurado (auditable y recolectable). */
@Component
public class LogChannel implements AlertChannel {

    private static final Logger alertas = LoggerFactory.getLogger("alertas.medicas");

    @Override
    public String nombre() {
        return "log";
    }

    @Override
    public Mono<Void> enviar(Alerta a) {
        return Mono.fromRunnable(() -> alertas.warn("{} [alertaId={} correlationId={}]", a.mensaje(), a.alertaId(), a.correlationId()));
    }
}
