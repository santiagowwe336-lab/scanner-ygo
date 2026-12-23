package app.ygoscanner.core;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Comparação de textos que leva em conta os erros comuns do OCR: trocar O por 0 ou I por 1 custa pouco;
 * trocar por uma letra sem semelhança, muito.
 */
final class Fuzzy {
    private Fuzzy() {}

    /** Custo de uma troca comum do OCR, de uma letra a mais ou a menos, e de um hífen a mais ou a menos. */
    static final float ALIKE = 0.3f, GAP = 0.9f, DASH = 0.1f;
    /** Custo de cada caractere que sobra nas pontas do texto lido, e o teto por ponta. */
    private static final float EDGE = 0.2f, MAX_EDGE = 0.6f;
    /** No texto procurado, casa com qualquer letra (usado no lugar das letras de idioma). */
    static final char ANY = '?';
    private static final float ANY_COST = 0.05f;

    private static final boolean[][] SIMILAR = new boolean[128][128];

    static {
        for (String group : new String[]{"0OQDU", "1ILT7", "5S", "8B", "2Z", "6G", "LC"})
            for (char a : group.toCharArray())
                for (char b : group.toCharArray()) SIMILAR[a][b] = true;
    }

    static float swap(char read, char want) {
        if (read == want) return 0;
        if (want == ANY) return read == '-' ? 1 : ANY_COST;
        return read < 128 && want < 128 && SIMILAR[read][want] ? ALIKE : 1;
    }

    private static float gap(char c) {
        return c == '-' || c == ' ' ? DASH : GAP;
    }

    /** Maiúsculas, sem acento, só letras e números ASCII; o resto vira um espaço (nenhum nas pontas). */
    static String words(String s) {
        String n = Normalizer.normalize(s.replace("ß", "ss").replace("Æ", "AE").replace("æ", "ae"), Normalizer.Form.NFKD)
                .toUpperCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) b.append(c);
            else if (Character.getType(c) == Character.NON_SPACING_MARK || c == '\'' || c == '’') continue;
            else if (b.length() > 0 && b.charAt(b.length() - 1) != ' ') b.append(' ');
        }
        int end = b.length();
        while (end > 0 && b.charAt(end - 1) == ' ') end--;
        return b.substring(0, end);
    }

    /** Texto de um código de edição: maiúsculas, só letras, números e hífen (inclusive os parecidos). */
    static String code(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = Character.toUpperCase(s.charAt(i));
            if ((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) b.append(c);
            else if (c == '-' || (c >= '\u2010' && c <= '\u2015') || c == '\u2212' || c == '_' || c == '~') b.append('-');
        }
        return b.toString();
    }

    /**
     * Menor custo para achar want dentro de read. Caracteres que sobram antes e depois contam um pouco,
     * para "SDY-006" preferir "SDY-006" a "DY-006". 0 = igual.
     */
    static float within(String read, String want) {
        return within(read, want, EDGE);
    }

    /** Como {@link #within}, mas o que sobra em volta não conta: want é uma palavra dentro de um texto. */
    static float inside(String read, String want) {
        return within(read, want, 0);
    }

    private static float within(String read, String want, float edge) {
        int n = read.length(), m = want.length();
        float[] prev = new float[n + 1], cur = new float[n + 1];
        for (int j = 1; j <= n; j++) prev[j] = Math.min(MAX_EDGE, prev[j - 1] + (read.charAt(j - 1) == '-' ? 0 : edge));
        for (int i = 1; i <= m; i++) {
            char w = want.charAt(i - 1);
            cur[0] = prev[0] + gap(w);
            for (int j = 1; j <= n; j++) {
                char r = read.charAt(j - 1);
                float s = prev[j - 1] + (r == '-' || w == '-' ? (r == w ? 0 : 1) : swap(r, w));
                cur[j] = Math.min(s, Math.min(prev[j] + gap(w), cur[j - 1] + gap(r)));
            }
            float[] t = prev;
            prev = cur;
            cur = t;
        }
        float best = Float.MAX_VALUE, tail = 0;
        for (int j = n; j >= 0; j--) {
            best = Math.min(best, prev[j] + tail);
            if (j > 0) tail = Math.min(MAX_EDGE, tail + (read.charAt(j - 1) == '-' ? 0 : edge));
        }
        return best;
    }

    /** Distância entre dois textos inteiros; para de calcular (e devolve limit) quando passa de limit. */
    static float distance(String a, String b, float limit) {
        int n = b.length();
        if (Math.abs(a.length() - n) * DASH >= limit) return limit;
        float[] prev = new float[n + 1], cur = new float[n + 1];
        for (int j = 1; j <= n; j++) prev[j] = prev[j - 1] + gap(b.charAt(j - 1));
        for (int i = 1; i <= a.length(); i++) {
            char x = a.charAt(i - 1);
            cur[0] = prev[0] + gap(x);
            float min = cur[0];
            for (int j = 1; j <= n; j++) {
                char y = b.charAt(j - 1);
                float s = prev[j - 1] + (x == y ? 0 : x == ' ' || y == ' ' ? 1 : swap(x, y));
                cur[j] = Math.min(s, Math.min(prev[j] + gap(x), cur[j - 1] + gap(y)));
                if (cur[j] < min) min = cur[j];
            }
            if (min >= limit) return limit;
            float[] t = prev;
            prev = cur;
            cur = t;
        }
        return Math.min(limit, prev[n]);
    }

    /** Semelhança entre dois textos já passados por {@link #words}: 1 = iguais, 0 = nada a ver. */
    static float similarity(String a, String b) {
        int max = Math.max(a.length(), b.length());
        if (max == 0) return 0;
        return 1 - distance(a, b, max) / max;
    }
}
