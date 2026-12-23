package app.ygoscanner.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.ygoscanner.core.Catalog.Card;

/** O que o OCR achou numa leitura da carta: códigos, senha, nome, idioma. */
public final class CardText {

    /** Uma linha lida. */
    public static final class Line {
        final String text;
        final List<String> words;
        /** Altura do meio da linha na carta em pé: 0 = topo, 1 = base. */
        final float y;

        public Line(String text, List<String> words, float y) {
            this.text = text;
            this.words = words;
            this.y = y;
        }
    }

    /** Códigos das cartas esperadas. */
    final List<CodeReader.Reading> codes = new ArrayList<>();
    /** Códigos de outras cartas da base. */
    final List<CodeReader.Reading> others = new ArrayList<>();
    /** Edições das cartas esperadas que um texto ruim lembra: só servem de sugestão. */
    final List<CodeReader.Reading> hints = new ArrayList<>();
    /** Código que não está na base (talvez de uma edição mais nova), ou null. */
    String unknownCode;
    /** Cartas cuja senha (8 dígitos) foi lida. */
    final Set<Card> passcodes = new LinkedHashSet<>();
    /** Cartas cujo nome se parece com o do topo da carta. */
    final List<NameIndex.Hit> names = new ArrayList<>();
    /** Idioma do texto corrido. */
    LanguageModel.Score language;
    /** Linha de direitos: 1 = a atual ("Studio Dice", desde 2020), -1 = a antiga ("Kazuki Takahashi"), 0 = não lida. */
    int era;
    /** Havia algum texto legível. */
    boolean any;

    /** O código de uma das cartas esperadas foi lido com firmeza. */
    boolean hasCode() {
        for (CodeReader.Reading r : codes) if (r.strong) return true;
        return false;
    }

    /** Encontra tudo isso nas linhas do OCR. */
    public static final class Reader {
        /** O nome fica acima desta altura; senha e direitos, abaixo da outra. */
        private static final float TITLE = 0.16f, FOOT = 0.9f;

        private final Catalog cat;
        private final CodeReader.Index codes;
        private final NameIndex names;
        private final LanguageModel model;

        public Reader(Catalog cat, CodeReader.Index codes, NameIndex names, LanguageModel model) {
            this.cat = cat;
            this.codes = codes;
            this.names = names;
            this.model = model;
        }

        /** expected: as cartas possíveis pela arte (vazio = arte desconhecida). */
        CardText read(List<Line> lines, Collection<Card> expected) {
            CardText t = new CardText();
            List<Card> cards = new ArrayList<>(expected);
            List<String> prose = new ArrayList<>();
            Map<Card, NameIndex.Hit> named = new HashMap<>();
            readCodes(t, lines, cards);
            for (Line l : lines) {
                if (l.y >= FOOT) t.era = era(l.text, t.era);
                if (l.y <= TITLE) title(l, cards, named);
                else if (l.y < FOOT && !CodeReader.worthTrying(l.text)) prose.add(prose(l));
            }
            t.names.addAll(named.values());
            t.names.sort((a, b) -> Float.compare(b.similarity, a.similarity));
            t.language = model.score(prose);
            return t;
        }

        /** Acrescenta a t os códigos e as senhas destas linhas. */
        void readCodes(CardText t, List<Line> lines, List<Card> cards) {
            for (Line l : lines) {
                int letters = 0;
                for (int i = 0; i < l.text.length(); i++) if (Character.isLetter(l.text.charAt(i))) letters++;
                t.any |= letters >= 3;
                for (String s : tokens(l)) {
                    int p = CodeReader.passcode(s);
                    Card byPass = p < 0 ? null : cat.byPasscode(p);
                    if (byPass != null) {
                        t.passcodes.add(byPass);
                        continue;
                    }
                    if (!CodeReader.worthTrying(s)) continue;
                    CodeReader.Reading r = CodeReader.match(s, cards);
                    if (r != null) {
                        keep(t.codes, r);
                        continue;
                    }
                    List<CodeReader.Reading> found = codes.lookup(s);
                    for (CodeReader.Reading o : found) if (o.cost <= found.get(0).cost + 0.01f) keep(t.others, o);
                    if (!found.isEmpty()) continue;
                    CodeReader.Reading hint = CodeReader.hint(s, cards);
                    if (hint != null) keep(t.hints, hint);
                    else if (CodeReader.modern(s) != null) t.unknownCode = CodeReader.modern(s);
                }
            }
            // Se o código de uma carta esperada foi lido, o resto são pedaços dele que casaram com outras.
            if (t.hasCode()) t.others.clear();
        }

        /** De cada edição de cada carta fica só a leitura mais parecida. */
        private static void keep(List<CodeReader.Reading> list, CodeReader.Reading r) {
            for (int i = 0; i < list.size(); i++) {
                CodeReader.Reading o = list.get(i);
                if (o.card != r.card || !o.key.equals(r.key)) continue;
                if (r.cost < o.cost) list.set(i, r);
                return;
            }
            list.add(r);
        }

        /** Trechos que podem ser um código ou a senha: a linha, cada palavra e cada par de palavras vizinhas. */
        private static Set<String> tokens(Line l) {
            Set<String> out = new LinkedHashSet<>();
            if (l.text.length() <= 24) out.add(l.text);
            for (int i = 0; i < l.words.size(); i++) {
                String w = l.words.get(i);
                if (w.length() >= 5) out.add(w);
                // "SGX3-" "PTI37": o OCR às vezes parte o código no hífen.
                if (i > 0 && (w.startsWith("-") || l.words.get(i - 1).endsWith("-"))) out.add(l.words.get(i - 1) + w);
            }
            return out;
        }

        private static String prose(Line l) {
            StringBuilder b = new StringBuilder();
            for (String w : l.words) if (!CodeReader.worthTrying(w)) b.append(w).append(' ');
            return b.length() == 0 ? l.text : b.toString();
        }

        private void title(Line l, List<Card> cards, Map<Card, NameIndex.Hit> named) {
            String[] forms = {l.text, null};
            // O atributo ("LUZ", "DARK") fica na mesma altura do nome e às vezes vem junto na linha.
            if (l.words.size() > 1) forms[1] = String.join(" ", l.words.subList(0, l.words.size() - 1));
            for (String f : forms) {
                if (f == null) continue;
                List<NameIndex.Hit> hits = new ArrayList<>(names.similar(f, 6, 0.72f));
                for (Card c : cards) {
                    NameIndex.Hit h = NameIndex.compare(f, c);
                    if (h.similarity >= 0.6f) hits.add(h);
                }
                for (NameIndex.Hit h : hits) named.merge(h.card, h, (a, b) -> b.similarity > a.similarity ? b : a);
            }
        }

        private static int era(String line, int known) {
            String t = Fuzzy.words(line);
            if (has(t, "SHUEISHA") || has(t, "STUDIO DICE")) return 1;
            return has(t, "TAKAHASHI") ? -1 : known;
        }

        /** A palavra está no texto, com no máximo uma letra errada a cada quatro. */
        private static boolean has(String text, String word) {
            return text.length() >= word.length() - 2 && Fuzzy.inside(text, word) <= word.length() / 4f;
        }
    }
}
