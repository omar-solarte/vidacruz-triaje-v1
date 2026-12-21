package co.vidacruz.asistente.infrastructure.rag;

import co.vidacruz.asistente.domain.Fragmento;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Carga el corpus oficial desde markdown: "# PROTO-001 — Titulo" y secciones "## Nombre".
 * Un fragmento = una seccion. Ampliar el corpus = anadir un .md, sin tocar codigo.
 */
public final class CorpusLoader {

    private static final Pattern TITULO = Pattern.compile("^#\\s+(PROTO-\\d+)\\s*[—–-]\\s*(.+)$");
    private static final Pattern SECCION = Pattern.compile("^##\\s+(.+)$");

    private CorpusLoader() {
    }

    public static List<Fragmento> cargar(String patron) {
        try {
            List<Fragmento> todos = new ArrayList<>();
            for (Resource r : new PathMatchingResourcePatternResolver().getResources(patron)) {
                try (InputStream in = r.getInputStream()) {
                    todos.addAll(parsear(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                }
            }
            if (todos.isEmpty()) {
                throw new IllegalStateException("El corpus de protocolos esta vacio: " + patron);
            }
            return todos;
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo leer el corpus de protocolos", e);
        }
    }

    public static List<Fragmento> parsear(String markdown) {
        List<Fragmento> out = new ArrayList<>();
        String protocolo = null;
        String titulo = null;
        String seccion = null;
        StringBuilder texto = new StringBuilder();
        for (String linea : markdown.split("\\R")) {
            Matcher t = TITULO.matcher(linea.strip());
            Matcher s = SECCION.matcher(linea.strip());
            if (t.matches()) {
                cerrar(out, protocolo, titulo, seccion, texto);
                protocolo = t.group(1);
                titulo = t.group(2).strip();
                seccion = null;
            } else if (s.matches()) {
                cerrar(out, protocolo, titulo, seccion, texto);
                seccion = s.group(1).strip();
            } else if (!linea.isBlank()) {
                texto.append(texto.length() > 0 ? " " : "").append(linea.strip());
            }
        }
        cerrar(out, protocolo, titulo, seccion, texto);
        return out;
    }

    private static void cerrar(List<Fragmento> out, String protocolo, String titulo, String seccion, StringBuilder texto) {
        if (protocolo != null && seccion != null && texto.length() > 0) {
            out.add(new Fragmento(protocolo + "#" + slug(seccion), protocolo, titulo, seccion, texto.toString()));
        }
        texto.setLength(0);
    }

    static String slug(String s) {
        String sinTildes = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return sinTildes.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
    }
}
