# ADR-004 · RAG con anti-alucinación en cuatro capas

* **Estado:** Aceptada · Cubre RN-05, RF-04A

## Contexto
Un LLM puede producir contenido clínico plausible pero falso. El requisito no es "reducir" alucinaciones sino
que **la respuesta clínica siempre esté sustentada en el corpus con cita válida**, y que, sin protocolo
relevante, la respuesta sea *exclusivamente* el aviso de ausencia.

Confiar solo en "dile al modelo que no invente" es insuficiente: es una garantía probabilística. Diseñamos para
que las garantías críticas sean **deterministas y verificables en código**.

## Decisión: defensa en profundidad

| Capa | Mecanismo | Tipo de garantía |
|---|---|---|
| 1. *Retrieval gate* | Búsqueda vectorial top-K con `similarityThreshold` mínimo. Si ningún fragmento lo supera ⇒ respuesta fija "no existe protocolo", **sin invocar al LLM** | Determinista. Cubre el caso "diabetes tipo 2" sin riesgo alguno |
| 2. Prompt cerrado | Sistema: "responde SOLO con los fragmentos; si no basta, `sinProtocolo=true`; sin conocimiento externo"; `temperature=0`; pregunta delimitada como dato no confiable | Probabilística (reduce) |
| 3. Citas por id + validación | El LLM no escribe nombres de protocolo: devuelve JSON `{respuesta, fragmentosUsados:[ids]}`. El validador exige ≥ 1 id y que **todos** pertenezcan al conjunto recuperado (⊆ corpus). Si no ⇒ respuesta inválida ⇒ aviso de "no existe protocolo" | Determinista |
| 4. Fuentes desde el corpus | `fuentes[]` se arman con metadatos del fragmento (`protocolo`, `seccion`), nunca con texto del LLM | Determinista |

Cuando el validador rechaza (capa 3) se incrementa `asistente_rag_total{resultado="rechazada_validacion"}` y se
registra el motivo: es la señal para recalibrar umbral o prompt.

### Fragmentación (chunking)
Un fragmento = **una sección de un protocolo** (Definición, Medidas iniciales, Contraindicaciones, …), con metadatos
`protocolo`, `titulo`, `seccion`, `fragmentoId`. Las secciones son autocontenidas y ya cortas (< 500 tokens); partir
más rompería el sentido clínico y mezclar protocolos permitiría citas cruzadas.

## Alternativas
* **Solo prompt** (sin umbral ni validación): descartado, no determinista.
* **Respuesta extractiva** (devolver el texto del corpus sin LLM): cero alucinación, pero no responde preguntas
  en lenguaje natural ni sintetiza; el reto pide IA generativa. Queda como modo degradado *posible* en evolución,
  no se activa porque el reto especifica 503 explícito.
* **Citas escritas por el LLM** (`PROTO-001`): el modelo puede inventar `PROTO-999`; por eso ids opacos validados.

## Consecuencias
(+) Casos 1, 2, 3 del enunciado cubiertos por tests con LLM simulado, incluidas alucinaciones forzadas (cita
inexistente ⇒ rechazada). (−) Falsos negativos si el umbral es alto: se prefiere decir "no hay protocolo" a
inventar (el coste clínico asimétrico lo justifica). (−) Umbral requiere calibración con preguntas reales.
