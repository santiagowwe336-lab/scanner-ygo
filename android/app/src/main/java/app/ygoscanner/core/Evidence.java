package app.ygoscanner.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.ygoscanner.core.Catalog.Card;
import app.ygoscanner.core.Catalog.Edition;

/**
 * Junta o que a arte e o texto disseram de uma mesma carta em vários quadros, e decide a carta, a edição
 * e o idioma. Cada pista vale pontos para a carta que ela aponta; a carta está decidida com {@link #NEED}
 * pontos e {@link #LEAD} de folga sobre a segunda.
 */
final class Evidence {
    static final float NEED = 2, LEAD = 1;
    /** Pontos da arte: só uma carta se parece / mais de uma se parece / lembra, mas não o bastante. */
    static final float ART_SURE = 2, ART_SHARED = 1, ART_NEAR = 1;
    /** Folga para decidir o idioma, e o peso das letras do código diante do texto corrido. */
    private static final float LANGUAGE_LEAD = 2.4f, LETTERS_WEIGHT = 3;

    /** Folga de um texto corrido tão claro que não perde para as letras do código. */
    private static final float LOUD = 12;

    /** As leituras de uma edição. */
    private static final class Code {
        int strong, weak;
        final Map<String, Float> letters = new LinkedHashMap<>(); // soma dos custos
        /** Leituras em que as letras do idioma saíram exatas. */
        final Map<Language, Integer> exact = new HashMap<>();
        String raw;
    }

    /** O que aponta para uma carta. */
    private static final class Clues {
        float art, name;
        int codeFrames, weakFrames, passFrames, nameFrames;
        final Map<String, Code> codes = new LinkedHashMap<>();
        final Map<String, Integer> hints = new LinkedHashMap<>();

        float points() {
            float p = art;
            if (codeFrames > 0 || weakFrames > 1) p += 1;
            if (passFrames > 0) p += passFrames > 1 ? 2.5f : 1.5f;
            if (name >= 0.9f) p += nameFrames > 1 ? 2 : 1.5f;
            else if (name >= 0.75f) p += 1;
            return p;
        }
    }

    private final Map<Card, Clues> clues = new LinkedHashMap<>();
    private final Map<String, Integer> unknownCodes = new LinkedHashMap<>();
    private LanguageModel.Score text;
    private final Map<Language, Float> nameIn = new HashMap<>(); // melhor semelhança do nome lido, por idioma
    private int era;
    /** Quantas leituras de texto entraram, e quantas não tinham nada legível. */
    int reads, blank;

    private Clues of(Card c) {
        return clues.computeIfAbsent(c, k -> new Clues());
    }

    void art(Card c, float points) {
        Clues k = of(c);
        k.art = Math.max(k.art, points);
    }

    /** A pessoa disse que é esta carta. */
    void chosen(Card c) {
        for (Clues k : clues.values()) k.art = 0;
        of(c).art = 100;
    }

    void text(CardText t) {
        reads++;
        if (!t.any) blank++;
        Set<Card> coded = new HashSet<>();
        for (List<CodeReader.Reading> list : Arrays.asList(t.codes, t.others))
            for (CodeReader.Reading r : list) {
                Clues k = of(r.card);
                if (coded.add(r.card)) {
                    if (r.strong) k.codeFrames++;
                    else k.weakFrames++;
                }
                Code c = k.codes.computeIfAbsent(r.key, x -> new Code());
                if (r.strong) c.strong++;
                else c.weak++;
                c.raw = r.raw;
                for (Map.Entry<String, Float> e : r.letters.entrySet()) c.letters.merge(e.getKey(), e.getValue(), Float::sum);
                Language l = Language.ofLetters(r.bestLetters());
                if (l != null && r.letters.get(r.bestLetters()) <= r.cost + 0.05f) c.exact.merge(l, 1, Integer::sum);
            }
        for (CodeReader.Reading r : t.hints) of(r.card).hints.merge(r.key, 1, Integer::sum);
        for (Card c : t.passcodes) of(c).passFrames++;
        names(t.names);
        if (t.unknownCode != null) unknownCodes.merge(t.unknownCode, 1, Integer::sum);
        if (t.language != null && (text == null || t.language.evidence > text.evidence)) text = t.language;
        if (t.era != 0) era = t.era;
    }

    /** O nome só conta se nenhum outro nome da base for quase tão parecido com o que foi lido. */
    private void names(List<NameIndex.Hit> hits) {
        if (hits.isEmpty()) return;
        NameIndex.Hit first = hits.get(0);
        String printed = first.printed();
        for (NameIndex.Hit h : hits)
            if (h.similarity > first.similarity - 0.08f && !h.printed().equals(printed)) return;
        for (NameIndex.Hit h : hits) {
            if (h.similarity <= first.similarity - 0.08f) break;
            Clues k = of(h.card);
            k.name = Math.max(k.name, h.similarity);
            if (h.similarity >= 0.9f) k.nameFrames++;
        }
        for (Language l : Language.values())
            nameIn.merge(l, first.similarity * (first.card.nameIn(l).equals(first.card.nameIn(first.language)) ? 1
                    : Fuzzy.similarity(printed, NameIndex.printed(first.card.nameIn(l)))), Math::max);
    }

    // ------------------------------------------------------------------ decisões

    /** A carta decidida, ou null. */
    Card card() {
        List<Card> r = ranked();
        if (r.isEmpty()) return null;
        float a = clues.get(r.get(0)).points(), b = r.size() > 1 ? clues.get(r.get(1)).points() : 0;
        return a >= NEED && a - b >= LEAD ? r.get(0) : null;
    }

    /** As cartas com alguma pista, da mais provável à menos. */
    List<Card> ranked() {
        List<Card> out = new ArrayList<>(clues.keySet());
        out.sort((x, y) -> Float.compare(clues.get(y).points(), clues.get(x).points()));
        return out;
    }

    /** As cartas entre as quais não deu para decidir: as que têm quase tantos pontos quanto a primeira. */
    List<Card> tied() {
        List<Card> out = new ArrayList<>();
        for (Card c : ranked())
            if (clues.get(c).art > 0 && clues.get(ranked().get(0)).points() - clues.get(c).points() < LEAD) out.add(c);
        return out;
    }

    /** O texto confirmou a carta: um código, a senha ou o nome dela foi lido. */
    boolean readFor(Card c) {
        Clues k = clues.get(c);
        return k != null && (k.codeFrames > 0 || k.weakFrames > 1 || k.passFrames > 0 || k.name >= 0.75f);
    }

    /** O nome ou a senha desta carta foi lido. */
    boolean named(Card c) {
        Clues k = clues.get(c);
        return k != null && (k.passFrames > 0 || k.name >= 0.75f);
    }

    /** A edição decidida da carta: uma leitura firme, ou duas aproximadas iguais. null se nenhuma ou empate. */
    String key(Card c) {
        Clues k = clues.get(c);
        if (k == null) return null;
        String best = null;
        int first = 0, second = 0;
        for (Map.Entry<String, Code> e : k.codes.entrySet()) {
            int n = e.getValue().strong * 2 + e.getValue().weak;
            if (n > first) {
                second = first;
                first = n;
                best = e.getKey();
            } else if (n > second) second = n;
        }
        return first >= 2 && second < first ? best : null;
    }

    /** A edição que os textos ruins mais lembram: serve de sugestão. null se nenhuma. */
    String maybe(Card c) {
        Clues k = clues.get(c);
        if (k == null) return null;
        Map<String, Integer> n = new LinkedHashMap<>(k.hints);
        for (Map.Entry<String, Code> e : k.codes.entrySet()) n.merge(e.getKey(), 10 * (e.getValue().strong * 2 + e.getValue().weak), Integer::sum);
        String best = null;
        for (Map.Entry<String, Integer> e : n.entrySet()) if (best == null || e.getValue() > n.get(best)) best = e.getKey();
        return best;
    }

    /** O texto lido em que esta edição foi reconhecida. */
    String raw(Card c, String key) {
        return clues.get(c).codes.get(key).raw;
    }

    /** Um código de outra carta lido quando a arte (ou o nome) diz que é esta, ou null. */
    CodeReader.Reading foreign(Card c) {
        for (Card o : ranked()) {
            Clues k = clues.get(o);
            if (o == c || k.codeFrames == 0) continue;
            for (Map.Entry<String, Code> e : k.codes.entrySet())
                if (e.getValue().strong > 0) return new CodeReader.Reading(o, e.getKey(), 0, true, e.getValue().letters, e.getValue().raw);
        }
        return null;
    }

    /** Um código fora da base lido em pelo menos dois quadros, ou null. */
    String unknownCode() {
        for (Map.Entry<String, Integer> e : unknownCodes.entrySet()) if (e.getValue() >= 2) return e.getKey();
        return null;
    }

    /** Qualquer texto com cara de código lido, mesmo uma vez só; null se nenhum. */
    String anyUnknownCode() {
        return unknownCodes.isEmpty() ? null : unknownCodes.keySet().iterator().next();
    }

    /** O idioma, juntando as letras do código, o texto corrido e o nome; null se não deu para decidir. */
    Language language(Card c, String key) {
        Code code = c == null || key == null ? null : clues.get(c).codes.get(key);
        Map<Language, Float> letters = code == null ? null : letters(code);
        // Letras claras contra um texto claro de outro idioma: uma das duas leituras está errada. Letras que
        // não saíram exatas perdem para um texto de sobra; exatas em duas leituras ganham de um texto curto.
        // No resto, espera outra leitura e, se nada mudar, vira pergunta.
        Language byLetters = letters == null ? null : clear(letters, 0.6f), byText = text == null ? null : text.decided();
        if (byLetters != null && byText != null && byLetters != byText) {
            int exact = code.exact.getOrDefault(byLetters, 0);
            boolean loud = text.lead() >= LOUD;
            return exact == 0 && loud ? byText : exact >= 2 && !loud ? byLetters : null;
        }
        Map<Language, Float> total = new HashMap<>();
        float name = 0;
        for (float s : nameIn.values()) name = Math.max(name, s);
        for (Language l : Language.values()) {
            float t = letters == null ? 0 : LETTERS_WEIGHT * Math.min(1.5f, letters.get(l));
            if (text != null) t += Math.min(8, text.behind(l));
            if (name >= 0.75f) t += Math.min(4, 10 * (name - nameIn.get(l)));
            total.put(l, t);
        }
        return clear(total, LANGUAGE_LEAD);
    }

    /** O idioma de menor custo, se os outros ficam pelo menos lead atrás. */
    private static Language clear(Map<Language, Float> cost, float lead) {
        Language best = null;
        for (Language l : Language.values()) if (best == null || cost.get(l) < cost.get(best)) best = l;
        for (Language l : Language.values()) if (l != best && cost.get(l) - cost.get(best) < lead) return null;
        return best;
    }

    /** Custo médio das letras de cada idioma no código, com o menor em zero. */
    private static Map<Language, Float> letters(Code code) {
        Map<Language, Float> out = new HashMap<>();
        float min = Float.MAX_VALUE;
        for (Map.Entry<String, Float> e : code.letters.entrySet()) {
            Language l = Language.ofLetters(e.getKey());
            if (l != null) out.merge(l, e.getValue() / (code.strong + code.weak), Math::min);
        }
        for (float f : out.values()) min = Math.min(min, f);
        for (Language l : Language.values()) out.put(l, out.containsKey(l) ? out.get(l) - min : 9);
        return out;
    }

    /** As letras a gravar no código: as mais parecidas com as lidas entre as do idioma decidido. */
    String letters(Card c, String key, Language language) {
        String best = null;
        float cost = Float.MAX_VALUE;
        Clues k = clues.get(c);
        Code code = k == null ? null : k.codes.get(key);
        if (code != null)
            for (Map.Entry<String, Float> e : code.letters.entrySet())
                if ((language == null || Language.ofLetters(e.getKey()) == language) && e.getValue() < cost) {
                    cost = e.getValue();
                    best = e.getKey();
                }
        if (best != null) return best;
        return language == null ? "" : language.modern();
    }

    /**
     * As edições da carta com essa chave. São duas quando existe a reimpressão de 25 anos: decide pelo
     * idioma (a original não saiu em todos) ou pela linha de direitos; sem isso, devolve as duas.
     */
    List<Edition> editions(Card c, String key, Language language) {
        List<Edition> all = c.editions(key);
        if (all.size() < 2) return all;
        List<Edition> out = new ArrayList<>();
        for (Edition e : all) if (language != null && e.in(language) && (era == 0 || (era > 0) == e.set.reprint())) out.add(e);
        if (out.isEmpty()) for (Edition e : all) if (language != null && e.in(language)) out.add(e);
        return out.isEmpty() ? all : out;
    }

    /** As pistas em uma linha, para o diário. */
    String describe() {
        StringBuilder b = new StringBuilder();
        for (Card c : ranked()) {
            Clues k = clues.get(c);
            if (b.length() > 200) break;
            b.append(c.name).append(" [arte ").append(k.art).append(", nome ").append(Math.round(k.name * 100)).append('%')
                    .append(", senha ").append(k.passFrames);
            for (Map.Entry<String, Code> e : k.codes.entrySet())
                b.append(", ").append(e.getKey()).append(' ').append(e.getValue().strong).append('+').append(e.getValue().weak)
                        .append(" \"").append(e.getValue().raw).append('"');
            b.append("] ");
        }
        b.append("leituras ").append(reads).append(" (").append(blank).append(" sem texto)");
        if (!unknownCodes.isEmpty()) b.append(", fora da base ").append(unknownCodes);
        if (text != null) b.append(", texto em ").append(text.best().label).append(" (").append(text.evidence).append(" trechos)");
        return b.toString();
    }

    /** O texto da carta foi lido o bastante para tentar decidir o idioma. */
    boolean hasText() {
        return text != null && text.evidence > 0;
    }
}
