package co.vidacruz.asistente.infrastructure.rag;

import co.vidacruz.asistente.application.FragmentoRecuperado;
import co.vidacruz.asistente.application.ProtocoloRetriever;
import co.vidacruz.asistente.domain.Fragmento;
import co.vidacruz.asistente.infrastructure.config.AsistenteProperties;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

/**
 * Recuperacion sobre SimpleVectorStore en memoria (ADR-010). La API de Spring AI es sincrona (HTTP bloqueante hacia
 * el proveedor de embeddings): se aisla en un scheduler acotado para no tocar el event loop.
 * La indexacion es perezosa y NO se cachea si falla, de modo que el pod arranca listo aunque el proveedor este caido.
 */
@Component
public class SpringAiProtocoloRetriever implements ProtocoloRetriever {

    private static final Logger log = LoggerFactory.getLogger(SpringAiProtocoloRetriever.class);

    private final SimpleVectorStore store;
    private final AsistenteProperties.Rag cfg;
    private final List<Fragmento> corpus;
    private final Map<String, Fragmento> porId = new HashMap<>();
    private final Scheduler scheduler = Schedulers.newBoundedElastic(8, 100, "llm-embeddings", 60, true);
    private final Mono<Void> indice;

    public SpringAiProtocoloRetriever(EmbeddingModel embeddingModel, AsistenteProperties props) {
        this.cfg = props.rag();
        this.store = SimpleVectorStore.builder(embeddingModel).build();
        this.corpus = CorpusLoader.cargar(cfg.protocolosLocation());
        corpus.forEach(f -> porId.put(f.id(), f));
        this.indice = Mono.fromRunnable(this::indexar)
                .subscribeOn(scheduler).then()
                // exito cacheado; error NO cacheado (se reintenta en la proxima consulta)
                .cache(v -> Duration.ofDays(3650), e -> Duration.ZERO, () -> Duration.ofDays(3650));
        log.info("Corpus cargado: {} fragmentos de {} protocolos", corpus.size(),
                corpus.stream().map(Fragmento::protocolo).distinct().count());
    }

    private void indexar() {
        List<Document> docs = corpus.stream()
                .map(f -> new Document(f.id(), f.protocolo() + " " + f.tituloProtocolo() + " — " + f.seccion() + ": " + f.texto(),
                        Map.of("protocolo", f.protocolo(), "seccion", f.seccion())))
                .toList();
        store.add(docs); // N llamadas de embedding (una vez)
        log.info("Corpus indexado en el vector store en memoria ({} documentos)", docs.size());
    }

    @Override
    public Mono<List<FragmentoRecuperado>> recuperar(String pregunta) {
        return indice.then(Mono.fromCallable(() -> {
            // Sin umbral en el almacen: asi se puede registrar la mejor similitud (calibracion) y filtrar aqui.
            List<Document> docs = store.similaritySearch(SearchRequest.builder()
                    .query(pregunta).topK(cfg.topK()).similarityThreshold(0.0).build());
            if (log.isDebugEnabled()) {
                // Solo puntajes: nunca el texto de la pregunta (puede contener datos clinicos).
                log.debug("RAG similitudes (umbral {}): {}", cfg.minSimilarity(), docs.stream()
                        .map(d -> d.getId() + "=" + String.format("%.3f", d.getScore() == null ? 0.0 : d.getScore()))
                        .toList());
            }
            return docs.stream()
                    .filter(d -> porId.containsKey(d.getId()))
                    .filter(d -> d.getScore() != null && d.getScore() >= cfg.minSimilarity())
                    .map(d -> new FragmentoRecuperado(porId.get(d.getId()), d.getScore()))
                    .toList();
        }).subscribeOn(scheduler));
    }
}
