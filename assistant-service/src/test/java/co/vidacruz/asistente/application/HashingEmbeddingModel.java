package co.vidacruz.asistente.application;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

/**
 * EmbeddingModel determinista para pruebas (sin red): bolsa de palabras normalizadas y "stemmed" hasheadas.
 * Permite probar el pipeline RAG completo con el corpus real de forma reproducible.
 */
public class HashingEmbeddingModel implements EmbeddingModel {

    static final int DIM = 512;
    private static final Set<String> STOP = Set.of("de", "la", "el", "en", "los", "las", "un", "una", "que", "se", "es",
            "para", "con", "por", "al", "del", "cuales", "cual", "cuando", "como", "si", "o", "y", "a", "lo", "sin", "mas", "son");

    private volatile RuntimeException fallo;

    public void fallar(RuntimeException e) {
        this.fallo = e;
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        if (fallo != null) {
            throw fallo;
        }
        List<Embedding> out = new ArrayList<>();
        int i = 0;
        for (String t : request.getInstructions()) {
            out.add(new Embedding(vector(t), i++));
        }
        return new EmbeddingResponse(out);
    }

    @Override
    public float[] embed(Document document) {
        return vector(document.getText());
    }

    static float[] vector(String texto) {
        float[] v = new float[DIM];
        String limpio = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
        for (String tok : limpio.split("[^a-z0-9]+")) {
            if (tok.length() < 3 || STOP.contains(tok)) {
                continue;
            }
            String raiz = tok.length() > 6 ? tok.substring(0, 6) : tok;
            v[Math.floorMod(raiz.hashCode(), DIM)] += 1f;
        }
        double norma = 0;
        for (float x : v) {
            norma += x * x;
        }
        norma = Math.sqrt(norma);
        if (norma > 0) {
            for (int k = 0; k < DIM; k++) {
                v[k] /= (float) norma;
            }
        }
        return v;
    }
}
