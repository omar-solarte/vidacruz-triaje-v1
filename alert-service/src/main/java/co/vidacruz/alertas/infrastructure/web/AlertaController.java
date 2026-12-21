package co.vidacruz.alertas.infrastructure.web;

import co.vidacruz.alertas.application.Alerta;
import co.vidacruz.alertas.infrastructure.channel.SseChannel;
import java.time.Duration;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/alertas")
public class AlertaController {

    private final SseChannel sse;

    public AlertaController(SseChannel sse) {
        this.sse = sse;
    }

    /** Stream SSE de escalamientos en tiempo real, con latido cada 15 s para mantener viva la conexion. */
    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Object>> stream() {
        Flux<ServerSentEvent<Object>> alertas = sse.stream()
                .map(a -> ServerSentEvent.<Object>builder(a).event("escalamiento").id(a.alertaId().toString()).build());
        Flux<ServerSentEvent<Object>> latido = Flux.interval(Duration.ofSeconds(15))
                .map(i -> ServerSentEvent.<Object>builder().comment("keepalive").build());
        return Flux.merge(alertas, latido);
    }

    @GetMapping("/recientes")
    public List<Alerta> recientes() {
        return sse.recientes();
    }
}
