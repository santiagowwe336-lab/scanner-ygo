package app.ygoscanner.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.ygoscanner.core.Catalog.Card;

/**
 * Busca de cartas pelo nome, em qualquer idioma do TCG: por digitação (search) ou pela linha do nome
 * lida pelo OCR (similar).
 */
public final class NameIndex {

    /** Uma carta cujo nome se parece com o texto. */
    public static final class Hit {
        public final Card card;
        /** Idioma do nome que casou. */
        public final Language language;
        /** O nome antigo que casou, ou null se foi o de hoje. */
        public final String oldName;
        /** 1 = igual. */
        public final float similarity;

        Hit(Card card, Language language, String oldName, float similarity) {
            this.card = card;
            this.language = language;
            this.oldName = oldName;
            this.similarity = similarity;
        }

        /** O nome que casou, normalizado, como aparece na carta. */
        String printed() {
            return NameIndex.printed(oldName == null ? card.nameIn(language) : oldName);
        }
    }

    private final Catalog cat;
    // Todos os nomes em sequência, já sem acento e em maiúsculas: 86 mil Strings soltas pesariam no celular.
    private final byte[] text;
    private final int[] start;      // start[i]..end[i] é o nome i, como impresso; até start[i+1], a nota dele
    private final int[] end;
    private final int[] owner;      // carta * nº de idiomas + idioma
    private final Map<Integer, String> old = new HashMap<>(); // i -> o nome, para os que são antigos
    private final long[] bigrams;   // assinatura do nome, para descartar rápido os que não se parecem

    public NameIndex(Catalog cat) {
        this.cat = cat;
        Language[] langs = Language.values();
        StringBuilder all = new StringBuilder(1 << 21);
        int max = 0, n = 0;
        for (Card c : cat.cards) max += langs.length + c.oldNames.length;
        int[] st = new int[max + 1], en = new int[max], ow = new int[max];
        for (Card c : cat.cards)
            for (int k = 0; k < langs.length + c.oldNames.length; k++) {
                Language l = k < langs.length ? langs[k] : Language.EN;
                String name = k < langs.length ? c.nameIn(l) : c.oldNames[k - langs.length], note = name.substring(noteAt(name));
                if (k >= langs.length) old.put(n, name);
                else if (l != Language.EN && name.equals(c.name)) continue;
                st[n] = all.length();
                all.append(printed(name));
                en[n] = all.length();
                ow[n++] = c.index * langs.length + l.ordinal();
                if (!note.isEmpty()) all.append(' ').append(Fuzzy.words(note));
            }
        st[n] = all.length();
        text = all.toString().getBytes(StandardCharsets.US_ASCII);
        start = Arrays.copyOf(st, n + 1);
        end = Arrays.copyOf(en, n);
        owner = Arrays.copyOf(ow, n);
        bigrams = new long[n];
        for (int i = 0; i < n; i++) bigrams[i] = signature(text, start[i], end[i]);
    }

    /** Nome como aparece na carta, normalizado: sem a nota final ("Zombie Master (Skill Card)" é impresso "Zombie Master"). */
    static String printed(String name) {
        return Fuzzy.words(name.substring(0, noteAt(name)));
    }

    /** Onde começa a nota entre parênteses que não está impressa na carta (o fim do nome se não há). */
    private static int noteAt(String name) {
        int p = name.endsWith(")") ? name.indexOf(" (") : -1;
        return p > 0 ? p : name.length();
    }

    private static long signature(byte[] s, int from, int to) {
        long b = 0;
        for (int i = from; i + 1 < to; i++) b |= 1L << ((s[i] * 31 + s[i + 1]) * 0x9E3779B1 >>> 26);
        return b;
    }

    private Hit hit(int i, float similarity) {
        int langs = Language.values().length;
        return new Hit(cat.cards.get(owner[i] / langs), Language.values()[owner[i] % langs], old.get(i), similarity);
    }

    // ------------------------------------------------------------------ digitação

    /**
     * Cartas cujo nome tem todas as palavras digitadas (ou começos de palavra), em qualquer idioma: primeiro
     * o nome igual, depois os que começam com o texto, depois os mais curtos. Vale também a nota entre
     * parênteses: "token shark" acha "Token (Shark and ...)".
     */
    public List<Hit> search(String typed, int max) {
        String q = Fuzzy.words(typed);
        if (q.isEmpty()) return Collections.emptyList();
        byte[][] words = new byte[Catalog.split(q, ' ').length][];
        String[] ws = Catalog.split(q, ' ');
        for (int i = 0; i < ws.length; i++) words[i] = ws[i].getBytes(StandardCharsets.US_ASCII);
        byte[] whole = q.getBytes(StandardCharsets.US_ASCII);
        Map<Integer, long[]> best = new HashMap<>(); // carta -> {nota, nome}
        for (int i = 0; i < owner.length; i++) {
            int from = start[i], to = start[i + 1];
            if (to - from < whole.length) continue;
            boolean all = true, starts = true;
            for (byte[] w : words) {
                int at = find(w, from, to);
                if (at < 0) {
                    all = false;
                    break;
                }
                starts &= at == from || text[at - 1] == ' ';
            }
            if (!all) continue;
            boolean prefix = matches(whole, from);
            int rank = prefix && (to - from == whole.length || end[i] - from == whole.length) ? 0 : prefix ? 1 : starts ? 2 : 3;
            long score = rank * 1000L + (to - from);
            int card = owner[i] / Language.values().length;
            long[] old = best.get(card);
            if (old == null || score < old[0]) best.put(card, new long[]{score, i});
        }
        List<long[]> found = new ArrayList<>(best.values());
        found.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        List<Hit> out = new ArrayList<>();
        for (long[] f : found.subList(0, Math.min(max, found.size())))
            out.add(hit((int) f[1], 1));
        return out;
    }

    private int find(byte[] w, int from, int to) {
        for (int i = from; i + w.length <= to; i++) if (matches(w, i)) return i;
        return -1;
    }

    private boolean matches(byte[] w, int at) {
        for (int j = 0; j < w.length; j++) if (text[at + j] != w[j]) return false;
        return true;
    }

    // ------------------------------------------------------------------ OCR

    /** As cartas de nome mais parecido com a linha lida, a partir de min de semelhança, da mais à menos. */
    public List<Hit> similar(String line, int max, float min) {
        String q = Fuzzy.words(line);
        if (q.length() < 4) return Collections.emptyList();
        byte[] b = q.getBytes(StandardCharsets.US_ASCII);
        long sig = signature(b, 0, b.length);
        int bits = Long.bitCount(sig);
        Map<Integer, Hit> best = new HashMap<>();
        for (int i = 0; i < owner.length; i++) {
            int len = end[i] - start[i];
            if (Math.min(len, b.length) < min * Math.max(len, b.length) * 0.9f) continue;
            if (Long.bitCount(sig & bigrams[i]) * 2 < bits) continue; // menos da metade dos pares de letras
            String name = new String(text, start[i], len, StandardCharsets.US_ASCII);
            int longest = Math.max(len, b.length);
            float s = 1 - Fuzzy.distance(q, name, (1 - min) * longest + 0.01f) / longest;
            if (s < min) continue;
            best.merge(owner[i] / Language.values().length, hit(i, s), (a, h) -> h.similarity > a.similarity ? h : a);
        }
        List<Hit> out = new ArrayList<>(best.values());
        out.sort((x, y) -> Float.compare(y.similarity, x.similarity));
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    /** Quanto a linha lida se parece com o nome desta carta (no idioma em que mais se parece). */
    static Hit compare(String line, Card c) {
        String q = Fuzzy.words(line);
        Hit best = new Hit(c, Language.EN, null, 0);
        for (Language l : Language.values()) {
            float s = Fuzzy.similarity(q, printed(c.nameIn(l)));
            if (s > best.similarity) best = new Hit(c, l, null, s);
        }
        for (String n : c.oldNames) {
            float s = Fuzzy.similarity(q, printed(n));
            if (s > best.similarity) best = new Hit(c, Language.EN, n, s);
        }
        return best;
    }
}
