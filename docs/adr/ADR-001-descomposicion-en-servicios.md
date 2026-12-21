# ADR-001 · Descomposición en tres microservicios

* **Estado:** Aceptada · **Contexto de decisión:** reto pide ≥ 2 servicios (Triage, Asistente); una descomposición adicional debe justificarse.

## Contexto
RF-06 exige alertar al equipo médico cuando un paciente se escala, sin fijar canal ni tecnología. Hay que decidir
dónde vive esa responsabilidad.

## Opciones
| Opción | A favor | En contra |
|---|---|---|
| A. Dentro de `triage-service` | Cero infraestructura nueva; latencia mínima | Acopla el núcleo clínico a sistemas externos (Teams/SMTP/SMS). Un webhook lento o caído afectaría el hilo del monitor SLA o exigiría aislarlo igualmente. Viola "triage nunca depende de nadie" |
| B. Dentro de `assistant-service` | Ya consume el topic | Mezcla "conocimiento clínico" (IA, 503 por LLM) con "notificación"; un fallo del LLM o un redeploy del RAG afectaría alertas críticas |
| **C. `alert-service` propio (elegida)** | Dominio, ciclo de fallo y escalado independientes; se suma canales sin tocar a nadie más; consumidor Kafka en grupo propio | Un servicio más que operar (imagen, probes, manifests) |

## Decisión
Tres servicios con comunicación **exclusivamente por eventos** (`triaje.eventos`). Sin llamadas HTTP entre ellos.
El `alert-service` es deliberadamente pequeño (≈ 5 clases): consumidor + puerto `AlertChannel` + 2 adaptadores.

## Consecuencias
* (+) `triage-service` no tiene dependencias salientes síncronas: su disponibilidad es la de PostgreSQL.
* (+) Cada servicio escala y se despliega solo; el asistente puede estar caído horas sin impacto clínico en triaje.
* (−) Consistencia **eventual** entre triaje y vista/alertas (segundos). Aceptable: ninguna decisión clínica se
  toma con la vista de Redis; la fuente de verdad es `triage-service`.
* (−) Más piezas: mitigado con un único `docker compose up` y manifests homogéneos.

## Alternativas descartadas
Separar `registro` de `clasificación` o `sla-monitor` de `triage` en servicios distintos: comparten el mismo
agregado y la misma transacción; separarlos crearía transacciones distribuidas sin ninguna ventaja de despliegue.
