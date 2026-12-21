package co.vidacruz.asistente.application;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import reactor.core.publisher.Mono;

/** Doble del proveedor LLM con comportamiento programable (el LLM debe poder mockearse). */
public class FakeLlm implements LlmGateway {

    private static final Pattern ID = Pattern.compile("\\[id=([^\\]]+)]");

    public final AtomicInteger llamadas = new AtomicInteger();
    private volatile Function<String, Mono<String>> comportamiento = FakeLlm::modeloHonesto;

    public void comportamiento(Function<String, Mono<String>> c) {
        this.comportamiento = c;
    }

    public void reset() {
        llamadas.set(0);
        comportamiento = FakeLlm::modeloHonesto;
    }

    @Override
    public Mono<String> generar(String systemPrompt, String userPrompt) {
        llamadas.incrementAndGet();
        return comportamiento.apply(userPrompt);
    }

    /** Responde citando el primer fragmento que recibio, como lo haria un modelo bien portado. */
    public static Mono<String> modeloHonesto(String userPrompt) {
        Matcher m = ID.matcher(userPrompt);
        String id = m.find() ? m.group(1) : "ninguno";
        return Mono.just("{\"sinProtocolo\": false, \"respuesta\": \"Segun el protocolo: ver fragmento.\", "
                + "\"fragmentosUsados\": [\"" + id + "\"]}");
    }
}
