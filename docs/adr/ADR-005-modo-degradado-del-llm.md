# ADR-005 · Resiliencia del proveedor LLM y modo degradado

* **Estado:** Aceptada

## Contexto
El proveedor de LLM es un tercero con latencia alta y variable, límites de tasa y caídas. Una consulta usa dos
llamadas remotas (embedding de la pregunta + generación). Requisito: *circuit breaker* con fallback explícito
(503 claro) y que ninguna otra capacidad se degrade (`/estado-urgencias`, triaje).

## Decisión
* **Resilience4j** (`resilience4j-reactor`): `TimeLimiter` (15 s) **dentro** de `CircuitBreaker` (ventana deslizante
  de 10 llamadas, abre al 50 % de fallos o llamadas lentas, 30 s abierto, 3 de prueba en half-open).
  Se aplican con operadores reactivos (`transformDeferred`) sobre cada llamada remota, sin bloquear.
* **Qué cuenta como fallo del circuito:** errores de transporte, 5xx, 429, timeout. **No** cuenta: "sin protocolo"
  o respuesta rechazada por el validador (son resultados de dominio, no fallos del proveedor).
* **Fallback:** `LlmNoDisponibleException` ⇒ `503 Service Unavailable`, `application/problem+json`,
  cabecera `Retry-After`, mensaje: *"El asistente clínico está en modo degradado: el proveedor de IA no está
  disponible. Consulte los protocolos impresos o reintente en unos instantes."* Sin contenido clínico.
* **Aislamiento (bulkhead):** las llamadas bloqueantes de Spring AI (embeddings) corren en un
  `Scheduler.boundedElastic` dedicado y acotado; el event loop nunca se bloquea.
* **El circuito no se comparte con nada más**: `/estado-urgencias` no pasa por él y la readiness del pod **no**
  incluye al LLM (si lo incluyera, una caída del proveedor sacaría el pod de balanceo y apagaría también la vista
  de urgencias).
* **Métrica:** `asistente_llm_latencia_seconds{operacion=chat|embedding,resultado}` + métricas del circuito.

## Alternativas
* Reintentos automáticos agresivos: amplifican la caída del proveedor y suben la latencia percibida del médico.
  Se permite **un** reintento solo para fallos de conexión.
* Respuesta extractiva como fallback: ver ADR-004; el reto fija 503.

## Consecuencias
(+) Falla rápido (el circuito abierto responde en µs); (+) degradación acotada a una sola capacidad.
(−) Con circuito abierto el médico no tiene asistencia hasta que el proveedor vuelva.
