package app.ygoscanner.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.ygoscanner.core.Catalog.Card;
import app.ygoscanner.core.Catalog.Edition;

/**
 * Regras para preencher e corrigir uma linha da coleção com o que a base sabe da carta. Trabalha só com
 * o que está na linha, então vale para a carta que acabou de ser lida e para as salvas há meses.
 */
public final class EntryRules {
    public enum Field {NOME, EDICAO, IDIOMA, RARIDADE}

    /** O que falta saber de uma linha, com a linha que resulta de cada resposta. */
    public static final class Question {
        public final Field field;
        public final String text;
        public final List<String> options;
        public final List<Entry> answers;

        Question(Field field, String text, Map<String, Entry> answers) {
            this(field, text, new ArrayList<>(answers.keySet()), new ArrayList<>(answers.values()));
        }

        private Question(Field field, String text, List<String> options, List<Entry> answers) {
            this.field = field;
            this.text = text;
            this.options = Collections.unmodifiableList(options);
            this.answers = Collections.unmodifiableList(answers);
        }

        /** A mesma pergunta com a resposta i em primeiro lugar. */
        Question first(int i) {
            List<String> o = new ArrayList<>(options);
            List<Entry> a = new ArrayList<>(answers);
            o.add(0, o.remove(i));
            a.add(0, a.remove(i));
            return new Question(field, text, o, a);
        }
    }

    /** Resultado de digitar um código. */
    public static final class Typed {
        /** A linha com o código aplicado, ou null se nada mudou. */
        public final Entry entry;
        /** O código existe na base, mas é desta outra carta (null = não é o caso). */
        public final Card other;
        /** A linha se a carta for trocada por {@link #other}. */
        public final Entry swapped;
        public final String message;

        Typed(Entry entry, Card other, Entry swapped, String message) {
            this.entry = entry;
            this.other = other;
            this.swapped = swapped;
            this.message = message;
        }
    }

    private final Catalog cat;
    private final CodeReader.Index codes;
    /** Com mais de uma raridade possível, usa a mais comum em vez de perguntar. */
    public volatile boolean commonest;

    public EntryRules(Catalog cat, CodeReader.Index codes) {
        this.cat = cat;
        this.codes = codes;
    }

    // ------------------------------------------------------------------ consulta

    /** A carta da linha; entre homônimas, a que tem o código. null se o nome não está na base ou é uma escolha. */
    public Card card(Entry e) {
        List<Card> named = cat.byName(e.name);
        String key = keyOf(e.code());
        for (Card c : named) if (key != null && !c.editions(key).isEmpty()) return c;
        return named.isEmpty() ? null : named.get(0);
    }

    /** "SGX3-PTI37" -> "SGX3|I37", ou null se não tem forma de código. */
    static String keyOf(String code) {
        int dash = code.indexOf('-');
        if (dash <= 0) return null;
        String rest = code.substring(dash + 1);
        return rest.length() < 3 ? null : code.substring(0, dash) + "|" + rest.substring(rest.length() - 3);
    }

    /** As letras de idioma do código: "SGX3-PTI37" -> "PT". */
    static String lettersOf(String code) {
        int dash = code.indexOf('-');
        return dash <= 0 || code.length() - dash - 1 < 3 ? "" : code.substring(dash + 1, code.length() - 3);
    }

    /** Edições da base para as quais a linha aponta: o código e, quando há a reimpressão de 25 anos, a coleção. */
    public List<Edition> editions(Entry e) {
        Card c = card(e);
        String key = keyOf(e.code());
        if (c == null || key == null) return Collections.emptyList();
        List<Edition> all = c.editions(key), named = new ArrayList<>();
        for (String o : Entry.options(e.edition))
            for (Edition x : all) if (o.endsWith("(" + x.set.name + ")") && !named.contains(x)) named.add(x);
        return named.isEmpty() ? all : named;
    }

    /** As raridades conhecidas para a edição da linha. */
    public List<String> rarities(Entry e) {
        return rarities(editions(e));
    }

    private List<String> rarities(List<Edition> editions) {
        Set<String> all = new LinkedHashSet<>();
        for (Edition x : editions) all.addAll(x.rarities);
        List<String> out = new ArrayList<>(all);
        if (editions.size() > 1) out.sort((a, b) -> cat.rarities.indexOf(a) - cat.rarities.indexOf(b));
        return out;
    }

    // ------------------------------------------------------------------ montar

    /**
     * Linha de uma carta reconhecida. editions: nenhuma = edição não identificada; duas = a original e a
     * reimpressão de 25 anos, sem saber qual. letters: as letras lidas no código.
     */
    public Entry build(Card card, List<Edition> editions, String letters, Language language) {
        List<String> eds = new ArrayList<>();
        for (Edition x : editions) eds.add(Entry.edition(x.code(letters), x.set.name));
        return new Entry(0, card.name, language == null ? "" : language.label, Entry.choice(eds), rarity("", editions));
    }

    /** A raridade para estas edições: a atual se ainda vale; senão a única, a escolha ou a mais comum. */
    private String rarity(String current, List<Edition> editions) {
        List<String> all = rarities(editions);
        if (all.contains(current)) return current;
        return commonest && !all.isEmpty() ? all.get(0) : Entry.choice(all);
    }

    // ------------------------------------------------------------------ corrigir

    public Entry withCard(Entry e, Card c) {
        Entry named = e.withName(c.name);
        String key = keyOf(e.code());
        List<Edition> eds = key == null ? Collections.emptyList() : c.editions(key);
        return eds.isEmpty() ? named.withEdition("").withRarity("") : withEditions(named, eds, lettersOf(e.code()));
    }

    public Entry withEdition(Entry e, Edition x) {
        Language l = Language.ofLabel(e.language);
        return withEditions(e, Collections.singletonList(x), lettersOf(code(x, l)));
    }

    private Entry withEditions(Entry e, List<Edition> eds, String letters) {
        List<String> names = new ArrayList<>();
        for (Edition x : eds) names.add(Entry.edition(x.code(letters), x.set.name));
        return e.withEdition(Entry.choice(names)).withRarity(rarity(e.rarity, eds));
    }

    /** Troca o idioma e, com ele, as letras do código. */
    public Entry withLanguage(Entry e, Language l) {
        Entry out = e.withLanguage(l.label);
        List<Edition> eds = editions(e), in = new ArrayList<>();
        for (Edition x : eds) if (x.in(l)) in.add(x);
        if (in.isEmpty()) in = eds; // a base não lista a coleção nesse idioma: vale o que a pessoa disse
        if (!in.isEmpty()) return withEditions(out, in, lettersOf(in.get(0).code(l)));
        String code = e.code();
        if (code.isEmpty() || Language.ofLetters(lettersOf(code)) == l) return out;
        String fixed = code.substring(0, code.indexOf('-') + 1) + l.modern() + code.substring(code.length() - 3);
        return out.withEdition(Entry.edition(fixed, e.setName()));
    }

    /** Aplica um código digitado: acha a edição da carta, ou avisa que ele é de outra carta. */
    public Typed withCode(Entry e, String typed) {
        String text = Fuzzy.code(typed);
        if (text.isEmpty()) return new Typed(null, null, null, "");
        if (text.indexOf('-') <= 0 || text.length() - text.indexOf('-') < 4)
            return new Typed(null, null, null, "\"" + text + "\" não tem a forma de um código, como LOB-PT001.");
        Card c = card(e);
        CodeReader.Reading r = c == null ? null : CodeReader.match(text, Collections.singletonList(c));
        if (r != null && r.strong) return new Typed(applied(e, r), null, null, "");
        List<CodeReader.Reading> others = codes.lookup(text);
        // Digitado fora da base: guarda como está. A raridade antiga era de outra edição.
        Entry as = e.withEdition(Entry.edition(text, cat.setName(text.substring(0, text.indexOf('-'))))).withRarity("");
        Language l = Language.ofLetters(lettersOf(text));
        if (l != null) as = as.withLanguage(l.label);
        if (!others.isEmpty()) {
            CodeReader.Reading o = others.get(0);
            return new Typed(as, o.card, applied(e.withName(o.card.name), o),
                    o.code() + " é um código de " + o.card.name + ".");
        }
        return new Typed(as, null, null, text + " não está na base para esta carta.");
    }

    private Entry applied(Entry e, CodeReader.Reading r) {
        String letters = r.bestLetters();
        Language l = Language.ofLetters(letters);
        List<Edition> eds = r.card.editions(r.key), in = new ArrayList<>();
        for (Edition x : eds) if (l != null && x.in(l)) in.add(x);
        return withEditions(l == null ? e : e.withLanguage(l.label), in.isEmpty() ? eds : in, letters);
    }

    // ------------------------------------------------------------------ perguntas

    /** O próximo dado que falta na linha, com as respostas possíveis; null se não falta nada. */
    public Question question(Entry e) {
        Map<String, Entry> a = new LinkedHashMap<>();
        if (Entry.isChoice(e.name)) {
            for (String n : Entry.options(e.name))
                for (Card c : cat.byName(n)) a.put(n, withCard(e, c));
            return new Question(Field.NOME, "Qual é a carta?", a);
        }
        Card c = card(e);
        List<Edition> eds = editions(e);
        if (Entry.isChoice(e.edition)) {
            for (Edition x : eds) a.put(label(x), withEditions(e, Collections.singletonList(x), lettersOf(e.code())));
            return new Question(Field.EDICAO, "Qual é a coleção?", a);
        }
        if (e.edition.isEmpty()) {
            if (c != null) {
                List<Edition> all = likelyFirst(c.editions, Language.ofLabel(e.language));
                Map<String, Integer> same = new HashMap<>(); // a original e a reimpressão de 25 anos têm o mesmo código
                for (Edition x : all) same.merge(withEdition(e, x).code(), 1, Integer::sum);
                for (Edition x : all) {
                    Entry r = withEdition(e, x);
                    a.put(same.get(r.code()) > 1 ? r.code() + ", " + label(x) : r.code(), r);
                }
            }
            return new Question(Field.EDICAO, "Qual é a edição?", a);
        }
        if (e.language.isEmpty()) {
            for (int known = 1; known >= 0; known--)
                for (Language l : Language.values()) {
                    boolean in = false;
                    for (Edition x : eds) in |= x.in(l);
                    if (in == (known == 1)) a.put(l.label, withLanguage(e, l));
                }
            return new Question(Field.IDIOMA, "Qual é o idioma?", a);
        }
        if (Entry.open(e.rarity)) {
            List<String> all = Entry.isChoice(e.rarity) ? Entry.options(e.rarity) : rarities(eds);
            for (String r : all.isEmpty() ? cat.rarities : all) a.put(r, e.withRarity(r));
            return new Question(Field.RARIDADE, "Qual é a raridade?", a);
        }
        return null;
    }

    /** As edições da carta cujo código, coleção, ano ou raridade tem o que foi digitado, as do idioma da linha na frente. */
    public List<Edition> find(Entry e, String typed) {
        Card c = card(e);
        Language l = Language.ofLabel(e.language);
        List<Edition> out = new ArrayList<>();
        if (c == null) return out;
        String[] words = EntryQuery.words(typed);
        for (Edition x : likelyFirst(c.editions, l))
            if (EntryQuery.has(Fuzzy.words(code(x, l) + " " + x.set.name + " " + x.set.year() + " " + String.join(" ", x.rarities)), words))
                out.add(x);
        return out;
    }

    /** O código da edição nesse idioma, ou nas letras preferidas da coleção se ele não é conhecido. */
    public static String code(Edition x, Language l) {
        return l == null ? x.code(x.set.letters[0]) : x.code(l);
    }

    /** As edições, com as que saíram nesse idioma na frente. */
    public static List<Edition> likelyFirst(List<Edition> editions, Language l) {
        List<Edition> out = new ArrayList<>(editions);
        if (l != null) out.sort((a, b) -> Boolean.compare(b.in(l), a.in(l)));
        return out;
    }

    /** "Reimpressão de 25 anos (2023)" ou "Original (2002)": as duas coleções de mesmo código. */
    private static String label(Edition x) {
        String year = x.set.year().isEmpty() ? "" : " (" + x.set.year() + ")";
        return (x.set.reprint() ? "Reimpressão de 25 anos" : "Original") + year;
    }

    // ------------------------------------------------------------------ depois de atualizar a base

    /**
     * As linhas com o que a base de hoje sabe e a da época não sabia, sem mexer no que a pessoa já decidiu: o
     * nome de hoje da carta e, se a raridade ainda está em aberto, todas as da edição.
     */
    public List<Entry> refreshed(Collection<Entry> rows) {
        List<Entry> out = new ArrayList<>(rows.size());
        for (Entry e : rows) {
            Card c = card(e);
            if (c != null) e = e.withName(c.name);
            if (Entry.open(e.rarity)) {
                Set<String> all = new LinkedHashSet<>(Entry.options(e.rarity));
                all.addAll(rarities(e));
                e = e.withRarity(Entry.choice(new ArrayList<>(all)));
            }
            out.add(e);
        }
        return out;
    }

    /**
     * Linhas salvas com uma raridade quando a base ainda não conhecia todas as da edição (revised: as
     * edições que ganharam raridades). Devolve cada uma já como escolha, com a raridade atual primeiro.
     */
    public List<Entry> toReview(Collection<Entry> rows, Set<String> revised) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : rows) {
            String key = keyOf(e.code());
            if (key == null || !revised.contains(key) || e.rarity.isEmpty()) continue;
            Set<String> all = new LinkedHashSet<>(Entry.options(e.rarity));
            int before = all.size();
            all.addAll(rarities(e));
            if (all.size() > before) out.add(e.withRarity(Entry.choice(new ArrayList<>(all))));
        }
        return out;
    }

    /** Todas as raridades, com as da edição da linha primeiro. */
    public List<String> allRarities(Entry e) {
        Set<String> all = new LinkedHashSet<>(rarities(e));
        all.addAll(cat.rarities);
        return new ArrayList<>(all);
    }

    /** Todos os idiomas, na ordem da planilha. */
    public static List<Language> languages() {
        return Arrays.asList(Language.values());
    }
}
