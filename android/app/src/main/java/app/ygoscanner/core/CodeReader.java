package app.ygoscanner.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.ygoscanner.core.Catalog.Card;
import app.ygoscanner.core.Catalog.Edition;

/**
 * Lê o código da edição ("LOB-EN001") e a senha (8 dígitos) no texto do OCR.
 *
 * O texto lido é comparado com os códigos que as cartas possíveis realmente têm, tolerando as trocas
 * comuns do OCR (O/0, I/1, S/5...). O prefixo e o número decidem a edição; as letras de idioma são
 * avaliadas à parte, contra as que a coleção usa: "ETCO-P056" é ETCO-PT056 com o T perdido, porque a
 * ETCO não tem código com uma letra só.
 */
public final class CodeReader {
    private CodeReader() {}

    /** Até aqui a leitura vale num quadro só (no máximo duas trocas comuns); até WEAK, precisa repetir. */
    static final float STRONG = 0.75f, WEAK = 1.3f;
    /** Folga exigida sobre a segunda edição mais parecida. */
    static final float GAP_STRONG = 0.5f, GAP_WEAK = 0.35f;
    /**
     * Folga que basta a um código lido igualzinho: a mesma carta pode estar em YS11-EN024 e YS17-EN024.
     * Ainda assim a leitura fica como aproximada, e só vale se repetir.
     */
    private static final float EXACT = 0.11f, GAP_EXACT = 0.2f;
    /** Custo extra de letras de idioma que a base não conhece para a coleção. */
    private static final float UNKNOWN_LETTERS = 0.2f;
    /** Custo de o OCR ter perdido uma das duas letras do idioma, ou as duas: não muda a edição. */
    private static final float LOST_ONE = 0.25f, LOST_BOTH = 0.5f;
    /** Peso das letras de idioma no desempate entre edições de prefixo parecido. */
    private static final float LETTERS_TIE = 0.4f;

    /** Até aqui o texto ainda lembra uma edição da carta: serve de sugestão, não de leitura. */
    private static final float HINT = 2.5f;

    /** Cara de código de edição: "LOB-EN001", "SDK-001", "SBC1-ENS11", "DL1-C001". */
    private static final Pattern CODE = Pattern.compile("[A-Z0-9]{2,5}-[A-Z]{0,3}[0-9]{2,4}");
    /** Os códigos de hoje, os únicos que podem faltar na base: "PHRE-PT033", "SBC1-ENS11". */
    private static final Pattern MODERN = Pattern.compile("(?<![A-Z0-9])[A-Z0-9]{4}-(EN|PT|SP|FR|DE|IT)[A-Z0-9][0-9]{2}(?![A-Z0-9])");

    /** Um texto lido que casa com uma edição de uma carta. */
    public static final class Reading {
        public final Card card;
        /** {@link Edition#key()}. */
        public final String key;
        /** 0 = igual. */
        public final float cost;
        /** Leitura boa o bastante para valer sozinha. */
        public final boolean strong;
        /** Letras de idioma possíveis e o custo de cada uma para o que foi lido (a menor é a mais parecida). */
        public final Map<String, Float> letters;
        public final String raw;

        Reading(Card card, String key, float cost, boolean strong, Map<String, Float> letters, String raw) {
            this.card = card;
            this.key = key;
            this.cost = cost;
            this.strong = strong;
            this.letters = letters;
            this.raw = raw;
        }

        /** O código como foi entendido, com as letras mais prováveis. */
        public String code() {
            return key.replace("|", "-" + bestLetters());
        }

        String bestLetters() {
            String best = "";
            float cost = Float.MAX_VALUE;
            for (Map.Entry<String, Float> e : letters.entrySet())
                if (e.getValue() < cost) {
                    cost = e.getValue();
                    best = e.getKey();
                }
            return best;
        }
    }

    /** Texto curto com hífen ou dígitos: vale tentar como código (o texto de efeito não vale). */
    static boolean worthTrying(String s) {
        int spaces = 0, digits = 0, dash = 0;
        String t = s.trim();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == ' ') spaces++;
            else if (c >= '0' && c <= '9') digits++;
            else if (c == '-' || c == '–' || c == '—') dash++;
        }
        int len = t.length() - spaces;
        return spaces <= 2 && len >= 5 && len <= 18 && (dash > 0 || (len <= 12 && digits >= 2));
    }

    /**
     * A edição de uma das cartas que o texto lembra, quando está ruim demais para valer como leitura:
     * "ART-EN07" lembra LART-EN073. null se não tem cara de código ou se lembra duas edições.
     */
    static Reading hint(String raw, List<Card> cards) {
        return CODE.matcher(Fuzzy.code(raw)).find() ? nearest(raw, cards, HINT) : null;
    }

    /** O código de hoje que aparece no texto, ou null: só ele pode ser de uma edição mais nova que a base. */
    static String modern(String raw) {
        Matcher m = MODERN.matcher(Fuzzy.code(raw));
        return m.find() ? m.group() : null;
    }

    /** Custo do prefixo e do número, com quaisquer letras no meio. */
    private static float keyCost(String text, Edition e) {
        boolean none = false, one = false, two = false;
        for (String l : e.set.letters) {
            none |= l.isEmpty();
            one |= l.length() == 1;
            two |= l.length() == 2;
        }
        String head = e.set.prefix + "-";
        return Math.min(Fuzzy.within(text, head + e.number) + (none ? 0 : LOST_BOTH),
                Math.min(Fuzzy.within(text, head + Fuzzy.ANY + e.number) + (one ? 0 : LOST_ONE),
                        Fuzzy.within(text, head + Fuzzy.ANY + Fuzzy.ANY + e.number) + (two ? 0 : UNKNOWN_LETTERS)));
    }

    /**
     * Quanto as letras de idioma lidas destoam das que a coleção usa. Só desempata prefixos parecidos:
     * LOB-A081 e LDB-P081 são da mesma carta, e o OCR troca O por D.
     */
    private static float strange(String text, Edition e, float keyCost) {
        float best = Float.MAX_VALUE;
        for (String l : e.set.letters) best = Math.min(best, Fuzzy.within(text, e.code(l)));
        return LETTERS_TIE * Math.max(0, Math.min(1.5f, best - keyCost));
    }

    /** Custo de cada forma de letras de idioma, entre as da coleção e as do código atual. */
    private static Map<String, Float> lettersCost(String text, List<Edition> editions) {
        Map<String, Float> out = new LinkedHashMap<>();
        for (Edition e : editions)
            for (String l : e.set.letters) out.computeIfAbsent(l, k -> Fuzzy.within(text, e.code(k)));
        for (Language l : Language.values())
            out.computeIfAbsent(l.modern(), k -> Fuzzy.within(text, editions.get(0).code(k)) + UNKNOWN_LETTERS);
        return out;
    }

    /**
     * A edição de uma das cartas que o texto mostra, ou null se nenhuma se parece o bastante ou se duas
     * se parecem igualmente.
     */
    public static Reading match(String raw, List<Card> cards) {
        return nearest(raw, cards, WEAK);
    }

    private static Reading nearest(String raw, List<Card> cards, float limit) {
        String text = Fuzzy.code(raw);
        if (text.length() < 5) return null;
        Map<String, Float> rank = new HashMap<>(); // por carta e edição, com o desempate
        Edition found = null;
        float best = Float.MAX_VALUE, cost = 0;
        for (Card c : cards)
            for (Edition e : c.editions) {
                float k = keyCost(text, e);
                if (k > limit + GAP_STRONG) continue;
                float r = k + strange(text, e, k);
                rank.merge(c.index + e.key(), r, Math::min);
                if (r >= best) continue;
                best = r;
                cost = k;
                found = e;
            }
        if (found == null || cost > limit) return null;
        float gap = Float.MAX_VALUE;
        for (Map.Entry<String, Float> o : rank.entrySet())
            if (!o.getKey().equals(found.card.index + found.key())) gap = Math.min(gap, o.getValue() - best);
        if (gap < (best <= EXACT ? GAP_EXACT : GAP_WEAK)) return null;
        return new Reading(found.card, found.key(), cost, cost <= STRONG && gap >= GAP_STRONG,
                lettersCost(text, found.card.editions(found.key())), raw.trim());
    }

    // ------------------------------------------------------------------ sem saber qual é a carta

    /** Letras que o OCR troca viram a mesma, para achar o código na base por igualdade. */
    private static String canonical(String s) {
        char[] c = s.toCharArray();
        for (int i = 0; i < c.length; i++) {
            int g = "OQDU".indexOf(c[i]) >= 0 ? '0' : "ILT7".indexOf(c[i]) >= 0 ? '1' : c[i] == 'S' ? '5'
                    : c[i] == 'B' ? '8' : c[i] == 'Z' ? '2' : c[i] == 'G' ? '6' : c[i];
            c[i] = (char) g;
        }
        return new String(c);
    }

    /** Índice de todos os códigos da base pela forma canônica. */
    public static final class Index {
        private final Map<String, List<Edition>> map = new HashMap<>();

        public Index(Catalog cat) {
            for (Card c : cat.cards)
                for (Edition e : c.editions)
                    map.computeIfAbsent(canonical(e.set.prefix) + "|" + canonical(e.number), k -> new ArrayList<>(1)).add(e);
        }

        /**
         * Cartas da base cujo código aparece no texto (igual ou com trocas comuns do OCR), da leitura mais
         * parecida para a menos. Vazio se o texto não tem um código da base.
         */
        public List<Reading> lookup(String raw) {
            String text = Fuzzy.code(raw);
            int n = text.length();
            Set<Edition> found = new HashSet<>();
            for (int a = 0; a + 5 <= n; a++)
                for (int p = 2; p <= 5 && a + p + 3 <= n; p++) {
                    int b = a + p;
                    if (text.substring(a, b).indexOf('-') >= 0) break;
                    boolean dash = text.charAt(b) == '-';
                    if (dash) b++;
                    for (int l = 0; l <= 2 && b + l + 3 <= n; l++) {
                        String number = text.substring(b + l, b + l + 3);
                        if (number.indexOf('-') >= 0) break;
                        List<Edition> es = map.get(canonical(text.substring(a, a + p)) + "|" + canonical(number));
                        if (es != null) found.addAll(es);
                    }
                }
            Map<String, Reading> best = new HashMap<>();
            for (Edition e : found) {
                float cost = keyCost(text, e);
                if (cost > STRONG) continue;
                Reading r = new Reading(e.card, e.key(), cost, true, lettersCost(text, e.card.editions(e.key())), raw.trim());
                Reading old = best.get(e.card.index + e.key());
                if (old == null || cost < old.cost) best.put(e.card.index + e.key(), r);
            }
            List<Reading> out = new ArrayList<>(best.values());
            out.sort((x, y) -> Float.compare(x.cost, y.cost));
            return out;
        }
    }

    // ------------------------------------------------------------------ senha

    /** A senha de 8 dígitos num texto lido ("4698641A" não é), ou -1. Aceita letras no lugar de dígitos. */
    static int passcode(String word) {
        String t = Fuzzy.code(word);
        if (t.length() != 8) return -1;
        int digits = 0, value = 0;
        for (int i = 0; i < 8; i++) {
            char c = t.charAt(i);
            int d = c >= '0' && c <= '9' ? c - '0' : "OQDU".indexOf(c) >= 0 ? 0 : c == 'I' || c == 'L' ? 1
                    : c == 'S' ? 5 : c == 'B' ? 8 : c == 'Z' ? 2 : c == 'G' ? 6 : -1;
            if (d < 0) return -1;
            if (c >= '0' && c <= '9') digits++;
            value = value * 10 + d;
        }
        return digits >= 6 ? value : -1;
    }
}
