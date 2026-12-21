#!/usr/bin/env python3
"""Evalua el RAG contra docs/rag/golden-set.tsv (solo biblioteca estandar).

Uso:  API_KEY=... python3 docs/rag/evaluar-golden-set.py [--url http://localhost:8082] [--scores]
  --scores  lee las similitudes de `docker compose logs` (requiere el asistente con
            LOGGING_LEVEL_CO_VIDACRUZ_ASISTENTE_INFRASTRUCTURE_RAG=DEBUG y las peticiones en serie).
Acierto: con_protocolo -> alguna fuente coincide con PROTO#seccion esperada (admite 'PROTO#*' y alternativas con '|'); NINGUNO -> cero fuentes.
Salida distinta de 0 si hay fallos.
"""
import argparse, csv, json, os, re, subprocess, sys, time, unicodedata, urllib.request, datetime

def norm(s): return unicodedata.normalize("NFD", s).encode("ascii", "ignore").decode().lower().strip()

def coincide(esperado, fuentes):
    """'PROTO-001#Seccion' exacto, o 'PROTO-001#*' = cualquier seccion de ese protocolo."""
    e = norm(esperado)
    if e.endswith("#*"): return any(x.startswith(e[:-1]) for x in fuentes)
    return e in fuentes

def consultar(url, key, pregunta):
    req = urllib.request.Request(url + "/asistente/consulta", method="POST",
        data=json.dumps({"pregunta": pregunta}).encode(),
        headers={"Content-Type": "application/json", "X-API-Key": key})
    t0 = time.time()
    try:
        with urllib.request.urlopen(req, timeout=60) as r: cuerpo, estado = json.load(r), r.status
    except urllib.error.HTTPError as e: cuerpo, estado = {"respuesta": e.read().decode()[:200], "fuentes": []}, e.code
    return estado, cuerpo, time.time() - t0

def similitudes(desde):
    out = subprocess.run(["docker", "compose", "logs", "--no-log-prefix", "--since", desde, "assistant-service"],
                         capture_output=True, text=True).stdout
    res = []
    for linea in out.splitlines():
        m = re.search(r"RAG similitudes \(umbral [\d.]+\): \[(.*?)\]", linea)
        if m:
            pares = re.findall(r"([\w#-]+)=([\d.]+)", m.group(1))
            res.append(max((float(v) for _, v in pares), default=0.0))
    return res

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", default="http://localhost:8082")
    ap.add_argument("--scores", action="store_true")
    ap.add_argument("--set", default=os.path.join(os.path.dirname(__file__), "golden-set.tsv"))
    a = ap.parse_args()
    key = os.environ.get("API_KEY", "local-dev-only-key")
    filas = list(csv.DictReader(open(a.set, encoding="utf-8"), delimiter="\t"))
    desde = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    res = []
    for f in filas:
        estado, cuerpo, seg = consultar(a.url, key, f["pregunta"])
        fuentes = {norm(x["protocolo"] + "#" + x["seccion"]) for x in cuerpo.get("fuentes", [])}
        if estado != 200: ok = False
        else: ok = any((not fuentes) if alt == "NINGUNO" else coincide(alt, fuentes) for alt in f["esperado"].split("|"))
        res.append({**f, "estado": estado, "ok": ok, "seg": seg, "fuentes": sorted(fuentes), "respuesta": cuerpo.get("respuesta", "")})
    if a.scores:
        sc = similitudes(desde)
        if len(sc) == len(res):
            for r, s in zip(res, sc): r["mejor_similitud"] = s
        else: print(f"AVISO: {len(sc)} lineas de similitud para {len(res)} preguntas; se omiten", file=sys.stderr)
    print(f"{'id':4} {'tipo':16} {'ok':3} {'sim':>5} {'seg':>5}  fuentes")
    for r in res:
        sim = f"{r['mejor_similitud']:.3f}" if "mejor_similitud" in r else "  -  "
        detalle = f"HTTP {r['estado']} (servicio, no calidad del RAG)" if r["estado"] != 200 else (', '.join(r['fuentes']) or '-')
        print(f"{r['id']:4} {r['tipo']:16} {'SI' if r['ok'] else 'NO':3} {sim:>5} {r['seg']:5.1f}  {detalle}")
    print()
    for tipo in dict.fromkeys(r["tipo"] for r in res):
        g = [r for r in res if r["tipo"] == tipo]
        print(f"{tipo:16} {sum(r['ok'] for r in g)}/{len(g)}")
    total = sum(r["ok"] for r in res)
    errores = sum(r["estado"] != 200 for r in res)
    print(f"TOTAL            {total}/{len(res)}" + (f"   ({errores} con error de servicio, repetir)" if errores else ""))
    conp = [r["mejor_similitud"] for r in res if r["tipo"] == "con_protocolo" and "mejor_similitud" in r]
    sinp = [r["mejor_similitud"] for r in res if r["tipo"] != "con_protocolo" and "mejor_similitud" in r]
    if conp and sinp:
        print(f"similitud con protocolo: min {min(conp):.3f} | sin protocolo: max {max(sinp):.3f}")
    sys.exit(0 if total == len(res) else 1)

main()
