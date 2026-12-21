package co.vidacruz.asistente.infrastructure.rag;

import co.vidacruz.asistente.application.LlmGateway;
import java.util.stream.Collectors;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Chat via Spring AI en modo streaming (WebClient): sin bloquear el event loop. Temperatura 0 por configuracion. */
@Component
public class SpringAiLlmGateway implements LlmGateway {

    private final ChatClient chatClient;

    public SpringAiLlmGateway(ChatClient.Builder builder) {
        this.chatClient = builder.build();
    }

    @Override
    public Mono<String> generar(String systemPrompt, String userPrompt) {
        return chatClient.prompt().system(systemPrompt).user(userPrompt)
                .stream().content()
                .collect(Collectors.joining())
                .filter(s -> !s.isBlank())
                .switchIfEmpty(Mono.error(new IllegalStateException("El proveedor devolvio una respuesta vacia")));
    }
}
