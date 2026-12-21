package co.vidacruz.triage.infrastructure.web;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Tope de tiempo por peticion a /triage/**. Si PostgreSQL deja de responder sin cerrar la conexion (red caida, proceso
 * congelado), la consulta ya enviada nunca vuelve y max-acquire-time del pool no aplica: sin este tope la peticion se
 * quedaria colgada. Al vencer, se cancela la cadena (la transaccion en curso se revierte) y se responde 503 con Retry-After.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class LimiteDeTiempoFilter implements WebFilter {

    private static final Logger log = LoggerFactory.getLogger(LimiteDeTiempoFilter.class);
    private static final byte[] CUERPO = ("""
            {"type":"urn:vidacruz:error:tiempo-agotado","title":"Servicio temporalmente no disponible","status":503,\
            "detail":"La operacion tardo demasiado. Reintente en unos segundos."}""").getBytes(StandardCharsets.UTF_8);

    private final Duration limite;

    public LimiteDeTiempoFilter(@Value("${triage.http.request-timeout:PT10S}") Duration limite) {
        this.limite = limite;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!exchange.getRequest().getPath().value().startsWith("/triage/")) {
            return chain.filter(exchange);
        }
        return chain.filter(exchange).timeout(limite).onErrorResume(TimeoutException.class, ex -> {
            if (exchange.getResponse().isCommitted()) {
                return Mono.error(ex);
            }
            log.error("Peticion {} {} excedio {}: la base de datos no responde", exchange.getRequest().getMethod(),
                    exchange.getRequest().getPath(), limite);
            var respuesta = exchange.getResponse();
            respuesta.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
            respuesta.getHeaders().set(HttpHeaders.RETRY_AFTER, "5");
            respuesta.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
            return respuesta.writeWith(Mono.just(respuesta.bufferFactory().wrap(CUERPO)));
        });
    }
}
