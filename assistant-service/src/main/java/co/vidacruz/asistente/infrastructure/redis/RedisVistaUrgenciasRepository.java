package co.vidacruz.asistente.infrastructure.redis;

import co.vidacruz.asistente.application.EstadoUrgencias;
import co.vidacruz.asistente.application.VistaUrgenciasRepository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Un SET por nivel con los pacienteId activos. SADD/SREM son idempotentes => at-least-once seguro. */
@Repository
public class RedisVistaUrgenciasRepository implements VistaUrgenciasRepository {

    static final String ULTIMO_EVENTO = "urgencias:ultimo-evento";
    private static final String[] NOMBRES = {"CRITICO", "URGENTE", "URGENTE_2", "NO_URGENTE", "NO_URGENTE_2"};

    private final ReactiveStringRedisTemplate redis;

    public RedisVistaUrgenciasRepository(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    static String clave(int nivel) {
        return "urgencias:activos:" + nivel;
    }

    @Override
    public Mono<Void> marcarActivo(int nivelNumero, String pacienteId) {
        return redis.opsForSet().add(clave(nivelNumero), pacienteId).then();
    }

    @Override
    public Mono<Void> marcarAlta(int nivelNumero, String pacienteId) {
        return redis.opsForSet().remove(clave(nivelNumero), pacienteId).then();
    }

    @Override
    public Mono<Void> registrarUltimoEvento(Instant ocurrido) {
        // Solo avanza: eventos reprocesados/atrasados no hacen retroceder el sello
        return redis.opsForValue().get(ULTIMO_EVENTO)
                .map(Instant::parse)
                .filter(actual -> !actual.isBefore(ocurrido))
                .switchIfEmpty(Mono.defer(() -> redis.opsForValue().set(ULTIMO_EVENTO, ocurrido.toString()).then(Mono.empty())))
                .then();
    }

    @Override
    public Mono<EstadoUrgencias> consultar() {
        return Flux.range(1, 5)
                .concatMap(n -> redis.opsForSet().size(clave(n)).defaultIfEmpty(0L))
                .collectList()
                .zipWith(redis.opsForValue().get(ULTIMO_EVENTO).map(Instant::parse).map(java.util.Optional::of)
                        .defaultIfEmpty(java.util.Optional.empty()))
                .map(t -> {
                    Map<String, Long> porNivel = new LinkedHashMap<>();
                    long total = 0;
                    for (int i = 0; i < 5; i++) {
                        long n = t.getT1().get(i);
                        porNivel.put(NOMBRES[i], n);
                        total += n;
                    }
                    return new EstadoUrgencias(total, porNivel, t.getT2().orElse(null));
                });
    }
}
