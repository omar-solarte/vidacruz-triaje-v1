# ADR-010 · Vector store, embeddings y librería de IA

* **Estado:** Aceptada

## Contexto
Corpus mínimo: 3 protocolos (~10 secciones). Debe ser extensible. Todo el stack debe ser reactivo; Spring AI y
LangChain4j son las opciones permitidas.

## Librería: **Spring AI 1.1**
Integración nativa con Spring Boot 3 (autoconfiguración, `ChatClient`, `VectorStore`, observabilidad Micrometer),
streaming reactivo vía WebClient. LangChain4j es igualmente válido; se elige Spring AI por coherencia con el
ecosistema (Micrometer, Boot, configuración) y menos código de pegamento. Proveedor **OpenAI-compatible**
(`base-url` configurable): sirve OpenAI, **Azure OpenAI** (objetivo natural en Azure) u Ollama local sin cambiar código.

## Vector store
| Opción | Reactivo | Infra extra | Veredicto |
|---|---|---|---|
| **`SimpleVectorStore` en memoria (elegida)** | Búsqueda CPU-bound sobre ~10 vectores (µs) | Ninguna | Suficiente y sin punto de fallo adicional |
| pgvector | Spring AI usa JDBC (**bloqueante**) | Postgres del asistente (hoy no existe) | Reservado a crecimiento del corpus |
| Redis Stack (RediSearch) | Cliente Jedis (**bloqueante**); exige imagen *redis-stack* | Cambia Redis estándar | Descartada |
| Azure AI Search | Sí | Servicio caro para 10 documentos | Evolución a gran escala |

Razón decisiva: con un corpus que cabe en kilobytes, in-memory es la opción de **menor riesgo y latencia**.
Trade-off asumido: el índice se recalcula al arrancar (N llamadas de embedding, una vez). Para evitar que el
arranque dependa del proveedor, la **indexación es perezosa y cacheada** (`Mono.cache` con reintento ante
fallo): el pod arranca listo aunque el LLM esté caído; la primera consulta indexa.
La búsqueda se ejecuta en `boundedElastic` (la API de Spring AI es síncrona) aunque sea barata.

## Embeddings
`text-embedding-3-small` (multilingüe, buen rendimiento en español, 1536 dim), configurable.
Consulta y fragmentos se normalizan igual; similitud coseno.

## Calibración del umbral
`rag.min-similarity` (por defecto 0.40) debe calibrarse con un *golden set* (preguntas con protocolo / sin
protocolo). Los tests usan un `EmbeddingModel` determinista (bolsa de palabras hasheada) para ser
reproducibles sin red; el umbral real se valida contra el proveedor en el ambiente de despliegue.

## Consecuencias
Corpus ampliable añadiendo `.md` a `src/main/resources/protocolos/` sin código. Migración a pgvector:
nueva implementación del puerto `ProtocoloRetriever`, sin tocar `RagService`.
