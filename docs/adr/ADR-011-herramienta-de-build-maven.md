# ADR-011 · Herramienta de build: Maven (multi-módulo) con Maven Wrapper

* **Estado:** Aceptada

## Contexto
El enunciado fija el stack (Spring Boot 3, WebFlux, R2DBC, Kafka, Resilience4j, Spring AI) pero **no** la herramienta
de build. Hay que elegir entre Maven y Gradle para un repositorio con tres servicios y una verificación reproducible
(`./mvnw verify`) que un evaluador pueda ejecutar sin instalar nada más que Java/Docker.

## Decisión
**Maven multi-módulo** con un POM padre (`co.vidacruz:urgencias-parent`) que fija versiones con `dependencyManagement`
y los BOM de Spring Boot, Spring AI y Resilience4j; **Maven Wrapper** (`mvnw`) versionado en el repositorio.
Pruebas unitarias con Surefire; pruebas de integración (`*IT`, Testcontainers) con Failsafe en la fase `verify`.

## Alternativas
| Opción | A favor | En contra |
|---|---|---|
| **Maven** (elegida) | Declarativo y predecible; convención dominante en Java empresarial; plugins de Spring Boot, Failsafe y Testcontainers sin fricción; cualquier revisor lo lee de inmediato | Builds repetidos más lentos; XML verboso |
| Gradle (Kotlin DSL) | Build incremental y caché más rápidos; DSL expresivo | Lógica de build programable que oculta comportamiento; más configuración para multi-módulo y separación unit/IT; mayor curva de lectura para el revisor |

## Consecuencias
* Versiones centralizadas en un solo lugar; los servicios no repiten versiones.
* El `Dockerfile` único se parametriza con `MODULE` y construye con `./mvnw -pl $MODULE -am`.
* CI y local ejecutan el mismo comando. Si el tiempo de build llegara a ser un problema (muchos módulos), migrar a
  Gradle sería un cambio aislado en la capa de build; el código no depende de la herramienta.
