package co.vidacruz.alertas.infrastructure.redis;

import co.vidacruz.alertas.application.AlertaDeduplicador;
import java.time.Duration;
import java.util.UUID;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class RedisAlertaDeduplicador implements AlertaDeduplicador {

    private final ReactiveStringRedisTemplate redis;

    public RedisAlertaDeduplicador(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Mono<Boolean> reservar(UUID eventId) {
        // SET key 1 NX EX 24h: atomico, multi-replica
        return redis.opsForValue().setIfAbsent("alertas:dedupe:" + eventId, "1", Duration.ofHours(24))
                .defaultIfEmpty(false);
    }
}
