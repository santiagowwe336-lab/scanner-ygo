package app.ygoscanner.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Descobre o idioma do texto da carta pelos trechos de 3 letras ("cao" é português, "ung" é alemão).
 * A tabela vem dos textos reais de milhares de cartas (language_model.py, no PC).
 */
public final class LanguageModel {
    private static final int N = Language.values().length;
    /** Folga (em logaritmo) sobre o segundo idioma para o texto sozinho decidir. */
    static final float NEED = 4f;

    /** O que um texto diz sobre o idioma. */
    public static final class Score {
        /** Custo de cada idioma (ordem de {@link Language}); o menor é o mais provável. */
        final float[] cost;
        /** Quantos trechos conhecidos foram somados. */
        final int evidence;

        Score(float[] cost, int evidence) {
            this.cost = cost;
            this.evidence = evidence;
        }

        public Language best() {
            int b = 0;
            for (int i = 1; i < N; i++) if (cost[i] < cost[b]) b = i;
            return Language.values()[b];
        }

        /** Quanto o custo desse idioma passa do menor (0 = é o mais provável). */
        float behind(Language l) {
            float min = Float.MAX_VALUE;
            for (float c : cost) min = Math.min(min, c);
            return cost[l.ordinal()] - min;
        }

        /** Folga do idioma mais provável sobre o segundo. */
        float lead() {
            float lead = Float.MAX_VALUE;
            for (Language l : Language.values()) if (l != best()) lead = Math.min(lead, behind(l));
            return lead;
        }

        /** Idioma decidido só pelo texto, ou null se a folga é pequena. */
        public Language decided() {
            return lead() >= NEED ? best() : null;
        }
    }

    private final Map<String, float[]> table = new HashMap<>(6000);

    /** Uma linha por trecho: o trecho ("_" no lugar do espaço) e o custo x 10 em cada idioma. */
    public LanguageModel(InputStream tsv) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(tsv, StandardCharsets.UTF_8));
        for (String line; (line = r.readLine()) != null; ) {
            String[] f = Catalog.split(line, '\t');
            if (f.length != N + 1) continue;
            float[] c = new float[N];
            for (int i = 0; i < N; i++) c[i] = Integer.parseInt(f[i + 1]) / 10f;
            table.put(f[0].replace('_', ' '), c);
        }
    }

    public Score score(Iterable<String> lines) {
        float[] cost = new float[N];
        int evidence = 0;
        for (String line : lines) {
            StringBuilder b = new StringBuilder(" ");
            String t = Fuzzy.words(line).toLowerCase(Locale.ROOT);
            for (int i = 0; i < t.length(); i++) {
                char c = t.charAt(i);
                if (c >= 'a' && c <= 'z') b.append(c);
                else if (b.charAt(b.length() - 1) != ' ') b.append(' ');
            }
            if (b.charAt(b.length() - 1) != ' ') b.append(' ');
            for (int i = 0; i + 3 <= b.length(); i++) {
                float[] c = table.get(b.substring(i, i + 3));
                if (c == null) continue;
                evidence++;
                for (int l = 0; l < N; l++) cost[l] += c[l];
            }
        }
        return new Score(cost, evidence);
    }
}
