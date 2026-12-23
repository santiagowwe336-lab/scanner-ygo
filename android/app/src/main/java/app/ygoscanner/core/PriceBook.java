package app.ygoscanner.core;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.ygoscanner.core.Catalog.Card;
import app.ygoscanner.core.Catalog.Edition;

/**
 * Os preços que o MYP Cards já informou e o que eles dizem de cada linha da coleção. De cada carta ficam
 * guardados os anúncios de todas as edições: corrigir a edição, a raridade ou o idioma não pede outra
 * consulta. Pode ser usado de qualquer thread.
 *
 * Uma consulta é o nome exato da carta, que traz todas as edições dela, ou um código do MYP
 * ("yugioh_lob-en005"), para a edição que não veio pelo nome.
 */
public final class PriceBook {
    private static final String GAME = "yugioh_";
    private static final long DAY = 24L * 60 * 60 * 1000;
    /** Um preço mais velho que isto é consultado de novo. */
    public static final long FRESH = 7 * DAY;
    /** Um preço tão velho é de uma carta que saiu da coleção: não vale a pena guardar. */
    private static final long KEEP = 90 * DAY;
    /**
     * Um código do MYP sem o nome do jogo: "lob-25-en005p1" é prefixo, marca da reimpressão de 25 anos, idioma,
     * número e variante (outra arte ou outra raridade da mesma edição).
     */
    private static final Pattern CODE =
            Pattern.compile("(.+?)(-25)?-(?:en|[a-z]{0,2}?)(?=.{0,2}\\d)([a-z0-9]{3})(p\\d+|_v\\d+|[a-z]{1,2})?");

    // ------------------------------------------------------------------ o que o MYP Cards responde

    /** O menor preço de carta em estado de nova (NM) num idioma e numa raridade. */
    public static final class Offer {
        final Language language;
        /** A raridade como o MYP a escreve, e na forma de comparar com a nossa. */
        final String rarity, kind;
        final long cents;

        public Offer(Language language, String rarity, long cents) {
            this.language = language;
            this.rarity = rarity;
            this.kind = kind(rarity);
            this.cents = cents;
        }
    }

    /** Um produto do MYP: a carta numa edição, com o que está à venda agora. */
    public static final class Product {
        final String code, edition, set, name, link, condition;
        final long least;
        final List<Offer> offers;
        /** A edição como a base a chama ("LOB|005"), ou "" se o código tem outra forma. */
        final String key;
        final boolean reprint, variant;
        private final String setWords;

        /**
         * least e condition: o menor preço em qualquer estado, só em português e inglês, e esse estado ("MP");
         * 0 e "" se não há. offers: só cartas em estado de nova.
         */
        public Product(String code, String edition, String set, String name, String link, long least, String condition,
                       List<Offer> offers) {
            this.code = code;
            this.edition = edition;
            this.set = set;
            this.name = name;
            this.link = link;
            this.least = least;
            this.condition = condition;
            this.offers = Collections.unmodifiableList(new ArrayList<>(offers));
            Matcher m = CODE.matcher(code.startsWith(GAME) ? code.substring(GAME.length()) : code);
            boolean known = m.matches();
            key = known ? (m.group(1) + "|" + m.group(3)).toUpperCase(Locale.ROOT) : "";
            reprint = known && m.group(2) != null || edition.endsWith("-25");
            variant = known && m.group(4) != null;
            setWords = Fuzzy.words(set);
        }
    }

    /** "Portuguese" -> PT; null se não é um idioma do TCG. */
    public static Language language(String myp) {
        switch (myp) {
            case "English": return Language.EN;
            case "Portuguese": return Language.PT;
            case "Spanish": return Language.ES;
            case "French": return Language.FR;
            case "Germany": case "German": return Language.DE;
            case "Italian": return Language.IT;
            default: return null;
        }
    }

    private static final Map<String, String> KINDS = new ConcurrentHashMap<>();

    /**
     * As palavras que distinguem uma raridade, em ordem: "Collector's Rare" e "Prismatic Style Collector’s
     * Rares" são a mesma, assim como "Duel Terminal Ultra Parallel Rare" e "Duel Terminal Technology Ultra Rare".
     */
    static String kind(String rarity) {
        return KINDS.computeIfAbsent(rarity, r -> {
            Set<String> w = new HashSet<>(Arrays.asList(EntryQuery.words(r)));
            boolean rare = w.removeAll(Arrays.asList("RARE", "RARES"));
            w.remove("STYLE");
            if (w.remove("NORMAL")) w.add("COMMON");
            if (w.contains("COLLECTORS") || w.contains("ULTIMATE")) w.remove("PRISMATIC");
            if (w.contains("TERMINAL")) w.removeAll(Arrays.asList("TECHNOLOGY", "PARALLEL"));
            if (w.isEmpty() && rare) return "RARE";
            List<String> sorted = new ArrayList<>(w);
            Collections.sort(sorted);
            return String.join(" ", sorted);
        });
    }

    // ------------------------------------------------------------------ o valor de uma linha

    /** O que se sabe do valor de uma linha. */
    public static final class Value {
        public enum Kind {
            /** Falta saber a carta ou a edição. */
            INDEFINIDO,
            /** O MYP ainda não foi consultado. */
            POR_BUSCAR,
            /** Ninguém anuncia uma carta assim. */
            SEM_ANUNCIO,
            /** cents é o preço. */
            PRECO,
            /** A raridade ou a coleção está em aberto: vai de cents a high. */
            FAIXA
        }

        public final Kind kind;
        public final long cents, high;
        /** O que o anúncio tem de diferente da linha: null e "" se nada. O estado só vem se não é de nova. */
        public final Language language;
        public final String rarity, condition;
        /** A página da carta no MYP, ou "". */
        public final String link;
        /** Quando o MYP informou, em milissegundos. */
        public final long when;

        private Value(Kind kind, long cents, long high, Language language, String rarity, String condition, String link, long when) {
            this.kind = kind;
            this.cents = cents;
            this.high = high;
            this.language = language;
            this.rarity = rarity;
            this.condition = condition;
            this.link = link;
            this.when = when;
        }

        private static Value none(Kind kind, String link, long when) {
            return new Value(kind, 0, 0, null, "", "", link, when);
        }

        /** Para ordenar: o preço, o menor da faixa ou -1. */
        long worth() {
            return kind == Kind.PRECO || kind == Kind.FAIXA ? cents : -1;
        }
    }

    /** A soma de várias linhas. */
    public static final class Sum {
        /** Só das linhas com um preço definido. */
        public final long cents;
        /** Quantas têm preço, quantas ninguém anuncia, quantas faltam buscar e quantas têm a edição ou a raridade em aberto. */
        public final int priced, none, waiting, open;
        /** Das em aberto, quantas têm uma faixa de preços. */
        public final int ranged;

        private Sum(long cents, int[] by) {
            this.cents = cents;
            priced = by[Value.Kind.PRECO.ordinal()];
            none = by[Value.Kind.SEM_ANUNCIO.ordinal()];
            waiting = by[Value.Kind.POR_BUSCAR.ordinal()];
            ranged = by[Value.Kind.FAIXA.ordinal()];
            open = by[Value.Kind.INDEFINIDO.ordinal()] + ranged;
        }
    }

    /** O que falta consultar. */
    public static final class Plan {
        /** A próxima consulta; null se está tudo em dia. */
        public final String next;
        /** É de uma carta que a pessoa está vendo agora. */
        public final boolean urgent;
        /** Consultas nunca feitas, e as que só precisam ser refeitas porque o preço está velho. */
        public final int missing, old;
        public final Sum sum;

        private Plan(String next, boolean urgent, int missing, int old, Sum sum) {
            this.next = next;
            this.urgent = urgent;
            this.missing = missing;
            this.old = old;
            this.sum = sum;
        }
    }

    private static final class Answer {
        final long when;
        final List<Product> products;

        Answer(long when, List<Product> products) {
            this.when = when;
            this.products = products;
        }
    }

    private final EntryRules rules;
    private final File file;
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();

    /** Lê os preços guardados em file. O arquivo pode sumir ou estragar: os preços são consultados de novo. */
    public PriceBook(File file, EntryRules rules, long now) {
        this.file = file;
        this.rules = rules;
        try {
            if (file.exists() && read(now)) rewrite();
        } catch (IOException e) {
            // O que deu para ler continua valendo.
        }
    }

    public Value value(Entry e) {
        if (Entry.open(e.name) || e.code().isEmpty()) return Value.none(Value.Kind.INDEFINIDO, "", 0);
        Language language = Language.ofLabel(e.language);
        boolean open = Entry.isChoice(e.edition) || Entry.open(e.rarity);
        List<Value> found = new ArrayList<>();
        String link = "";
        long when = Long.MAX_VALUE;
        for (String edition : Entry.options(e.edition)) {
            Entry one = e.withEdition(edition);
            Answer a = answer(one);
            if (a == null) return Value.none(Value.Kind.POR_BUSCAR, "", 0);
            when = Math.min(when, a.when);
            if (link.isEmpty() && !a.products.isEmpty()) link = a.products.get(0).link;
            List<String> known = rules.rarities(one);
            for (String r : wanted(e.rarity, known, a.products)) {
                Value v = best(a, r, language, known.size() == 1 && known.contains(r));
                if (v != null) found.add(v);
            }
        }
        if (found.isEmpty()) return Value.none(Value.Kind.SEM_ANUNCIO, link, when);
        if (!open) return found.get(0);
        long low = Long.MAX_VALUE, high = 0;
        for (Value v : found) {
            low = Math.min(low, v.cents);
            high = Math.max(high, v.cents);
        }
        return new Value(Value.Kind.FAIXA, low, high, null, "", "", link, when);
    }

    /** As raridades que a linha pode ter nesta edição, que tem as known. */
    private static Collection<String> wanted(String rarity, List<String> known, List<Product> products) {
        if (!Entry.open(rarity)) return Collections.singletonList(rarity);
        List<String> options = new ArrayList<>(Entry.options(rarity));
        if (!known.isEmpty()) options.retainAll(known);
        if (!options.isEmpty()) return options;
        if (!known.isEmpty()) return known;
        Set<String> all = new LinkedHashSet<>(); // edição fora da base: as que estão à venda
        for (Product p : products) for (Offer o : p.offers) all.add(o.rarity);
        return all;
    }

    /**
     * O anúncio mais parecido com a carta e, entre os iguais nisso, o mais barato; null se nenhum serve. language:
     * null se falta saber. only: a edição só saiu nesta raridade, então um anúncio com outra está escrito errado,
     * mas é desta carta.
     */
    private static Value best(Answer a, String rarity, Language language, boolean only) {
        String kind = kind(rarity);
        Offer best = null;
        Product from = null;
        int rank = Integer.MAX_VALUE;
        for (Product p : a.products)
            for (Offer o : p.offers) {
                boolean same = o.kind.equals(kind);
                if (!same && !only) continue;
                boolean common = o.language == Language.PT || o.language == Language.EN;
                int r = (same ? 0 : 100) + (o.language == language ? 0 : common ? 10 : 20) + (p.variant ? 1 : 0);
                if (r > rank || r == rank && o.cents >= best.cents) continue;
                best = o;
                from = p;
                rank = r;
            }
        if (best != null)
            return new Value(Value.Kind.PRECO, best.cents, best.cents, language == null || best.language == language ? null : best.language,
                    best.kind.equals(kind) ? "" : best.rarity, "", from.link, a.when);
        if (!only) return null;
        for (Product p : a.products) if (p.least > 0 && (from == null || p.least < from.least)) from = p;
        return from == null ? null : new Value(Value.Kind.PRECO, from.least, from.least, null, "", from.condition, from.link, a.when);
    }

    // ------------------------------------------------------------------ consultas

    /** Uma consulta por código, e não pelo nome. */
    public static boolean isCode(String question) {
        return question.startsWith(GAME);
    }

    /** O endereço da consulta pelo nome não aceita barra: "D/D Savant Kepler" só pode ser achada pelo código. */
    private static boolean onlyByCode(Entry e) {
        return e.name.indexOf('/') >= 0;
    }

    /** O código da edição no MYP: "yugioh_lob-25-en005". one tem uma edição só. */
    private String codeOf(Entry one) {
        String code = one.code(), letters = "EN";
        List<Edition> eds = rules.editions(one);
        if (!eds.isEmpty() && !eds.get(0).set.has(letters)) letters = eds.get(0).set.letters[0];
        return (GAME + code.substring(0, code.indexOf('-')) + (Catalog.reprint(one.setName()) ? "-25-" : "-") + letters
                + code.substring(code.length() - 3)).toLowerCase(Locale.ROOT);
    }

    /** Os produtos da edição de one, pelo código ou, se o MYP usa outro (o das coleções regionais), pelo nome dela. */
    private static List<Product> of(Entry one, List<Product> all) {
        String key = EntryRules.keyOf(one.code()), set = Fuzzy.words(one.setName());
        boolean reprint = Catalog.reprint(one.setName());
        List<Product> out = new ArrayList<>();
        for (Product p : all) if (p.key.equals(key) && p.reprint == reprint) out.add(p);
        if (out.isEmpty() && !set.isEmpty()) for (Product p : all) if (p.setWords.equals(set)) out.add(p);
        return out;
    }

    /** O que se sabe da edição de one; null se falta consultar. */
    private Answer answer(Entry one) {
        long when = 0;
        if (!onlyByCode(one)) {
            Answer a = answers.get(one.name);
            if (a == null) return null;
            List<Product> found = of(one, a.products);
            if (!found.isEmpty()) return new Answer(a.when, found);
            when = a.when;
        }
        if (EntryRules.keyOf(one.code()) == null) return new Answer(when, Collections.emptyList());
        Answer a = answers.get(codeOf(one));
        if (a == null) return null;
        List<Product> found = new ArrayList<>();
        for (Product p : a.products) if (same(p, one)) found.add(p);
        return new Answer(a.when, found);
    }

    /** O MYP dá alguns códigos a outra carta: o nome precisa bater, mesmo que escrito de outro jeito ou o antigo. */
    private boolean same(Product p, Entry e) {
        List<String> names = new ArrayList<>(Collections.singletonList(e.name));
        Card c = rules.card(e);
        if (c != null) names.addAll(Arrays.asList(c.oldNames));
        String theirs = Fuzzy.words(p.name);
        for (String n : names) {
            String ours = Fuzzy.words(n);
            if (ours.equals(theirs) || Fuzzy.similarity(ours, theirs) >= 0.8f) return true;
            if (Math.min(ours.length(), theirs.length()) >= 6 && (ours.contains(theirs) || theirs.contains(ours))) return true;
        }
        return false;
    }

    /** A consulta que falta para a linha, ou que é mais velha que since; null se ela está em dia. */
    private String ask(Entry e, long since) {
        if (Entry.open(e.name)) return null;
        Answer byName = onlyByCode(e) ? null : answers.get(e.name);
        if (!onlyByCode(e) && (byName == null || byName.when < since)) return e.name;
        for (String edition : Entry.options(e.edition)) {
            Entry one = e.withEdition(edition);
            if (EntryRules.keyOf(one.code()) == null || byName != null && !of(one, byName.products).isEmpty()) continue;
            String question = codeOf(one);
            Answer a = answers.get(question);
            if (a == null || a.when < since) return question;
        }
        return null;
    }

    public Sum sum(Collection<Entry> rows) {
        long cents = 0;
        int[] by = new int[Value.Kind.values().length];
        for (Entry e : rows) {
            Value v = value(e);
            by[v.kind.ordinal()]++;
            if (v.kind == Value.Kind.PRECO) cents += v.cents;
        }
        return new Sum(cents, by);
    }

    /**
     * O que consultar agora. rows: da mais antiga à mais nova; recent: as que entraram desde que o app abriu;
     * first: a que a pessoa está editando, ou null; since: refazer as consultas anteriores a este momento;
     * failed: as consultas que deram errado, que ficam para o fim, senão uma só prenderia as outras.
     */
    public Plan plan(List<Entry> rows, Set<Long> recent, Entry first, long since, Set<String> failed) {
        Set<String> missing = new HashSet<>(), old = new HashSet<>();
        String next = first == null ? null : ask(first, 0), oldest = null, last = null;
        if (next != null) missing.add(next);
        if (failed.contains(next)) {
            last = next;
            next = null;
        }
        boolean urgent = next != null;
        long age = Long.MAX_VALUE;
        for (int i = rows.size() - 1; i >= 0; i--) {
            Entry e = rows.get(i);
            String question = ask(e, since);
            if (question == null) continue;
            Answer a = answers.get(question);
            boolean seen = !(a == null ? missing : old).add(question);
            if (failed.contains(question)) {
                if (last == null) last = question;
            } else if (a == null) {
                if (next != null && (urgent || !recent.contains(e.id))) continue;
                next = question;
                urgent = recent.contains(e.id);
            } else if (!seen && a.when < age) {
                oldest = question;
                age = a.when;
            }
        }
        return new Plan(next != null ? next : oldest != null ? oldest : last, urgent, missing.size(), old.size(), sum(rows));
    }

    // ------------------------------------------------------------------ textos

    /** 123456 -> "1.234,56". */
    public static String reais(long cents) {
        StringBuilder b = new StringBuilder(String.valueOf(cents / 100));
        for (int i = b.length() - 3; i > 0; i -= 3) b.insert(i, '.');
        return b.append(',').append(cents / 10 % 10).append(cents % 10).toString();
    }

    /** O valor da linha como vai para a planilha: "1234,56", ou "" se não há um preço definido. */
    public String cell(Entry e) {
        Value v = value(e);
        return v.kind == Value.Kind.PRECO ? reais(v.cents).replace(".", "") : "";
    }

    // ------------------------------------------------------------------ arquivo

    /** Guarda a resposta de uma consulta; products vazio = o MYP não tem a carta. */
    public synchronized void put(String question, long when, List<Product> products) {
        Answer a = new Answer(when, new ArrayList<>(products));
        answers.put(question, a);
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write(lines(question, a).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // Sem gravar, o preço ainda vale enquanto o app estiver aberto.
        }
    }

    /** Uma consulta: "?" com a data, um "=" por produto, uma linha por anúncio e "." no fim, que diz que está inteira. */
    private static String lines(String question, Answer a) {
        StringBuilder b = new StringBuilder(256);
        line(b, "?", a.when, question);
        for (Product p : a.products) {
            line(b, "=", p.code, p.edition, p.set, p.name, p.link, p.least, p.condition);
            for (Offer o : p.offers) line(b, o.language.name(), o.rarity, o.cents);
        }
        line(b, ".");
        return b.toString();
    }

    private static void line(StringBuilder b, Object... fields) {
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) b.append('\t');
            b.append(fields[i].toString().replaceAll("[\\t\\r\\n]", " "));
        }
        b.append('\n');
    }

    /** Devolve se vale a pena regravar o arquivo: mais da metade dele já não serve. */
    private boolean read(long now) throws IOException {
        int dead = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String question = null;
            long when = 0;
            List<String[]> body = new ArrayList<>();
            for (String line; (line = r.readLine()) != null; ) {
                String[] f = Catalog.split(line, '\t');
                try {
                    if (f[0].equals("?")) {
                        question = null; // a anterior ficou pela metade
                        when = Long.parseLong(f[1]);
                        question = f[2];
                        body.clear();
                    } else if (!f[0].equals(".")) body.add(f);
                    else if (question != null) {
                        if (now - when > KEEP || when - now > DAY) dead++; // o relógio do celular estava adiantado
                        else if (answers.put(question, new Answer(when, products(body))) != null) dead++;
                        question = null;
                    }
                } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
                    question = null; // linha estragada: ignora só esta consulta
                    dead++;
                }
            }
        }
        return dead > answers.size();
    }

    private static List<Product> products(List<String[]> body) {
        List<Product> out = new ArrayList<>();
        String[] p = null;
        List<Offer> offers = new ArrayList<>();
        for (int i = 0; i <= body.size(); i++) {
            String[] f = i == body.size() ? null : body.get(i);
            if (f != null && !f[0].equals("=")) {
                offers.add(new Offer(Language.valueOf(f[0]), f[1], Long.parseLong(f[2])));
                continue;
            }
            if (p != null) out.add(new Product(p[1], p[2], p[3], p[4], p[5], Long.parseLong(p[6]), p[7], offers));
            p = f;
            offers.clear();
        }
        return out;
    }

    private synchronized void rewrite() throws IOException {
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            for (Map.Entry<String, Answer> a : answers.entrySet()) out.write(lines(a.getKey(), a.getValue()).getBytes(StandardCharsets.UTF_8));
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
