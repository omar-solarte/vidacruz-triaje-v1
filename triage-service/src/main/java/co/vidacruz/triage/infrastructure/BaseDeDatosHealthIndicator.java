package co.vidacruz.triage.infrastructure;

import io.r2dbc.spi.Connection;
import io.r2dbc.spi.ConnectionFactory;
import io.r2dbc.spi.ValidationDepth;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.ReactiveHealthIndicator;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Salud de PostgreSQL con plazo propio. El indicador estandar de R2DBC no tiene limite de tiempo: con la base
 * congelada (sin cerrar el socket) la consulta de validacion no vuelve y el endpoint de readiness se cuelga en lugar
 * de responder DOWN, de modo que el pod nunca saldria del balanceo.
 */
@Component("baseDeDatos")
public class BaseDeDatosHealthIndicator implements ReactiveHealthIndicator {

    private final ConnectionFactory connectionFactory;
    private final Duration plazo;

    public BaseDeDatosHealthIndicator(ConnectionFactory connectionFactory,
                                      @Value("${triage.health.db-timeout:PT3S}") Duration plazo) {
        this.connectionFactory = connectionFactory;
        this.plazo = plazo;
    }

    @Override
    public Mono<Health> health() {
        return Mono.usingWhen(Mono.from(connectionFactory.create()),
                        (Connection c) -> Mono.from(c.validate(ValidationDepth.REMOTE)),
                        Connection::close)
                .map(ok -> ok ? Health.up().build() : Health.down().build())
                .timeout(plazo)
                .onErrorResume(e -> Mono.just(Health.down().withException(e).build()));
    }
}
