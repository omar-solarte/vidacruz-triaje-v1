# ADR-007 · Reporte de operación (RF-05): SQL avanzado, sin agregar en memoria

* **Estado:** Aceptada

## Decisión
Una sola sentencia SQL (CTE encadenados) ejecutada con R2DBC `DatabaseClient`; la aplicación solo mapea filas.

```sql
WITH horas AS (                       -- 1. todas las horas del rango (incluye las vacías)
  SELECT generate_series(date_trunc('hour', :desde), date_trunc('hour', :hasta - interval '1 microsecond'),
                         interval '1 hour') AS hora),
base AS (                             -- 2. pacientes del rango + espera en minutos
  SELECT date_trunc('hour', p.fecha_registro) AS hora, p.nivel,
         EXTRACT(EPOCH FROM (p.fecha_primera_consulta - p.fecha_registro)) / 60.0 AS espera_min
  FROM paciente p WHERE p.fecha_registro >= :desde AND p.fecha_registro < :hasta),
ranked AS (                           -- 3. window functions: posición y tamaño por hora
  SELECT b.*, ROW_NUMBER() OVER (PARTITION BY hora ORDER BY espera_min) AS rn,
         COUNT(espera_min) OVER (PARTITION BY hora)                      AS n_espera
  FROM base b)
SELECT h.hora,
       COUNT(r.nivel)                                   AS total,
       COUNT(*) FILTER (WHERE r.nivel = 1)              AS critico, … (por nivel)
       AVG(r.espera_min)                                AS espera_promedio_min,
       MIN(r.espera_min) FILTER (WHERE r.espera_min IS NOT NULL
                                 AND r.rn >= CEIL(0.95 * r.n_espera)) AS espera_p95_min
FROM horas h LEFT JOIN ranked r ON r.hora = h.hora
GROUP BY h.hora ORDER BY h.hora;
```

* **p95 por *nearest-rank*** con `ROW_NUMBER() OVER` y `COUNT() OVER`: determinista y verificable a mano
  (con n valores ordenados, el p95 es el elemento en la posición ⌈0,95·n⌉). Alternativa:
  `percentile_cont(0.95) WITHIN GROUP (…)`, que interpola; se prefirió nearest-rank porque el valor
  reportado es un tiempo realmente observado y exige *window functions*, que pide el enunciado.
  Los `NULL` de espera (alta directa) se ordenan al final y se excluyen de `n_espera`.
* **`FILTER`** para el conteo por nivel: una pasada, sin `CASE` ni subconsultas repetidas.
* **`generate_series`** + `LEFT JOIN` devuelve también horas sin pacientes (series continuas para gráficos).
* Rango máximo (31 días) para acotar el coste; `desde < hasta` obligatorio (400 si no).
* Índice `(fecha_registro)` para el filtro del rango.

## Verificación
`ReporteOperacionIT` inserta un conjunto controlado (esperas conocidas) en PostgreSQL real (Testcontainers) y
compara total, conteos, promedio y p95 con valores calculados a mano. Test adicional: rango sin datos.

## Consecuencias
(+) Un viaje a BD, memoria O(horas) en la app. (−) Lógica estadística vive en SQL (menos portable): aceptado y
documentado; el repositorio expone la consulta tras el puerto `ReporteRepository`.
