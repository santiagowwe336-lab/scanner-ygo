package app.ygoscanner.core;

import java.io.IOException;
import java.time.LocalTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

import app.ygoscanner.core.Catalog.Card;
import app.ygoscanner.core.Catalog.Edition;

/**
 * Decide, quadro a quadro, que carta está na câmera e quando salvá-la.
 *
 * A arte aponta a carta (ou as cartas: há artes iguais em cartas diferentes) e o texto confirma e traz a
 * edição e o idioma. Quando a arte não está na base, o texto identifica a carta sozinho, desde que duas
 * pistas independentes concordem, e a arte fica aprendida para a próxima vez.
 *
 * Nunca trava: depois de alguns segundos salva o que descobriu, e o que faltou vira uma pergunta. O
 * motivo de cada dificuldade fica disponível para a tela.
 *
 * Não é thread-safe: chamar sempre da mesma thread (a da análise da câmera).
 */
public final class ScanEngine {
    public enum State {PRONTO, CONFIRMANDO, LENDO}

    public enum Tone {NEUTRO, AZUL, AMBAR, VERDE, CINZA, VERMELHO}

    public static final class Params {
        /**
         * Diferença da arte até a qual a carta é reconhecida; até a qual ela é clara mesmo com reflexo; e até
         * a qual ao menos lembra uma carta (nos testes no PC, quadros sem carta ficaram em 0,346 ou mais).
         */
        public double limite = 0.30, limiteForte = 0.15, perto = 0.33;
        /**
         * Folga sobre a segunda carta para a arte decidir sozinha. Com reflexo o hash fica menos confiável:
         * nos testes no PC, a única carta trocada (de 357) foi com reflexo e folga de 0,064.
         */
        public double margem = 0.05, margemReflexo = 0.10;
        /** Segundos: tentando ler o código; sem ver a carta até considerar que saiu; até explicar a dificuldade. */
        public double tempoLeitura = 4.0, tempoSaida = 1.5, tempoDificuldade = 1.5;
        /** Segundos com uma carta de arte desconhecida até passar a ler o texto dela inteiro. */
        public double tempoDesconhecida = 0.5;
        /** Segundos a mais para decidir o idioma (ou a tiragem) depois de lido o código. */
        public double tempoIdioma = 1.5;
        /** Segundos esperando aparecer na câmera a carta que a pessoa indicou. */
        public double tempoIndicada = 20;
        /** Quadros com a mesma carta para confirmá-la, se o texto não confirmar antes. */
        public int votos = 2;
    }

    /** Um quadro da câmera já comparado com as artes da base. */
    public static final class Frame {
        final ArtMatcher.Match art;
        final ImageCheck.Look look;
        /** Foto da carta para a tela (no Android, um Bitmap); só é criada se for usada. null se o quadro já passou. */
        final Supplier<Object> photo;

        public Frame(ArtMatcher.Match art, ImageCheck.Look look, Supplier<Object> photo) {
            this.art = art;
            this.look = look;
            this.photo = photo;
        }
    }

    /** O que vale a pena ler num quadro. */
    static final class Request {
        /** Cartas possíveis pela arte; nenhuma = arte desconhecida. */
        final List<Card> cards;
        /** Ler a carta inteira, e não só a metade de baixo, onde fica o código. */
        final boolean whole;
        /** Só falta o código: ler só a linha dele. */
        final boolean codeOnly;

        Request(List<Card> cards, boolean whole, boolean codeOnly) {
            this.cards = cards;
            this.whole = whole;
            this.codeOnly = codeOnly;
        }
    }

    /** A última carta salva. */
    public static final class Last {
        /** A linha como foi salva; a atual (talvez já corrigida) está na coleção, com o mesmo id. */
        public final Entry entry;
        public final Object image;
        /** O que não foi identificado e por quê, uma frase por item. */
        public final List<String> notes;
        /** Edição lida sem certeza ("SGX3|I37"), ou null. */
        final String maybe;

        Last(Entry entry, Object image, List<String> notes, String maybe) {
            this.entry = entry;
            this.image = image;
            this.notes = notes;
            this.maybe = maybe;
        }
    }

    public static final class Status {
        public final String text;
        public final Tone tone;

        Status(String text, Tone tone) {
            this.text = text;
            this.tone = tone;
        }
    }

    /** Recebe a arte de uma carta que só foi reconhecida pelo texto. */
    public interface Learner {
        void learn(Card card, long[] hash);
    }

    /** A carta que está na frente da câmera, do primeiro quadro até ser salva. */
    private final class Reading {
        final Evidence evidence = new Evidence();
        /** Nenhuma carta da base se parece com a arte: só o texto pode dizer qual é. */
        final boolean unknownArt;
        /** Cartas que a arte já apontou. */
        final Set<Card> cards = new LinkedHashSet<>();
        double seen, deadline = Double.MAX_VALUE, keySince = -1;
        int votes, moving;
        float bestDist = 9;
        Object image;
        long[] hash;
        /** Dois quadros bons deram praticamente o mesmo hash: serve para aprender a arte. */
        boolean steady;

        Reading(boolean unknownArt) {
            this.unknownArt = unknownArt;
        }

        /** Guarda o hash e a foto do melhor quadro. */
        void look(Frame f) {
            boolean good = !f.look.moving && !f.look.glare && !f.look.blurry && !f.look.dark;
            if (good && hash != null && hash != f.art.hash && CardHasher.distance(hash, f.art.hash) <= LEARN_SAME * ArtMatcher.N_BITS)
                steady = true;
            if (good || hash == null) hash = f.art.hash;
            if (f.look.moving || f.art.dist() >= bestDist) return;
            Object photo = f.photo.get();
            if (photo == null) return;
            bestDist = f.art.dist();
            image = photo;
        }

        void add(Frame f, List<Card> possible, CardText text, double now) {
            seen = now;
            votes++;
            moving = f.look.moving ? moving + 1 : 0;
            look(f);
            for (Card c : possible) {
                cards.add(c);
                evidence.art(c, possible.size() == 1 ? Evidence.ART_SURE : Evidence.ART_SHARED);
            }
            if (possible.isEmpty())
                for (ArtMatcher.Near n : f.art.ranking.subList(0, Math.min(5, f.art.ranking.size())))
                    if (n.dist < 0.40f) evidence.art(n.card, Evidence.ART_NEAR);
            if (text != null) evidence.text(text);
        }

        /** Já dá para dizer qual é a carta (ou o grupo de cartas de arte igual). */
        boolean confirmed() {
            Card c = evidence.card();
            if (unknownArt) return c != null;
            return votes >= params.votos || (c != null && evidence.readFor(c));
        }
    }

    /** A carta salva há pouco, que pode ainda estar na frente da câmera. */
    private static final class Saved {
        final Collection<Card> cards;
        final long[] hash;
        final double at;
        double seen;
        /** Desde que foi salva sempre houve algo na moldura: pode ser a mesma carta. */
        boolean stayed = true;

        Saved(Collection<Card> cards, long[] hash, double now) {
            this.cards = cards;
            this.hash = hash;
            this.at = this.seen = now;
        }
    }

    /** Um quadro em que havia algo na moldura, mas a carta não foi reconhecida. */
    private static final class Seen {
        final double t;
        final Frame f;

        Seen(double t, Frame f) {
            this.t = t;
            this.f = f;
        }
    }

    /** Mais que isto entre dois quadros bons, a arte não está firme o bastante para ser aprendida. */
    private static final double LEARN_SAME = 0.15;
    /** Hash a menos disto do da carta salva: é ela que continua ali, mesmo sem ser reconhecida. */
    private static final double STILL_SAME = 0.25;
    /** Cartas de arte parecida consideradas juntas. */
    private static final int GROUP = 6;

    private final Catalog cat;
    private final CollectionStore store;
    private final EntryRules rules;
    private final Learner learner;
    public final Params params = new Params();
    public boolean ocrOk = true;
    public boolean paused;

    private Reading reading, rival;
    /** Carta que a pessoa indicou e que ainda não voltou à câmera, e até quando esperar por ela. */
    private Card chosen;
    private double chosenUntil;
    private Saved saved;
    private Last last;
    private final ArrayDeque<Seen> seen = new ArrayDeque<>();
    private double troubleSince = -1, lastPresent = -1e9, lastKnown = -1e9, lastWork;
    private int saves;
    private String message = "", error = "";
    private double messageUntil;
    private final ArrayDeque<String> journal = new ArrayDeque<>();

    public ScanEngine(Catalog cat, CollectionStore store, EntryRules rules, Learner learner) {
        this.cat = cat;
        this.store = store;
        this.rules = rules;
        this.learner = learner;
    }

    public State state() {
        if (chosen != null) return State.LENDO;
        if (reading == null || (reading.unknownArt && !reading.confirmed())) return State.PRONTO;
        return reading.deadline == Double.MAX_VALUE ? State.CONFIRMANDO : State.LENDO;
    }

    public Last last() {
        return last;
    }

    /** Quantas cartas a câmera já salvou. A tela sabe que entrou uma nova quando este número muda. */
    public int saves() {
        return saves;
    }

    // ------------------------------------------------------------------ um quadro

    /** As cartas que a arte aponta: nenhuma = não reconhecida; uma = certa; várias = artes quase iguais. */
    List<Card> possible(Frame f) {
        List<ArtMatcher.Near> r = f.art.ranking;
        if (r.isEmpty() || r.get(0).dist > params.limite) return Collections.emptyList();
        double margin = f.look.glare && r.get(0).dist > params.limiteForte ? params.margemReflexo : params.margem;
        List<Card> out = new ArrayList<>();
        for (ArtMatcher.Near n : r) if (n.dist - r.get(0).dist < margin && out.size() < GROUP) out.add(n.card);
        return out;
    }

    private boolean present(Frame f) {
        return f.look.present || f.look.moving || f.art.dist() <= params.perto;
    }

    private static boolean meet(Collection<Card> a, Collection<Card> b) {
        return !Collections.disjoint(a, b);
    }

    /** A carta que acabou de ser salva continua na frente da câmera. */
    private boolean stillSaved(Frame f, List<Card> cards, double now) {
        if (saved == null || now - saved.seen >= params.tempoSaida) return false;
        if (!cards.isEmpty()) return meet(cards, saved.cards);
        return saved.hash != null && CardHasher.distance(saved.hash, f.art.hash) <= STILL_SAME * ArtMatcher.N_BITS;
    }

    /** O quadro mostra a mesma carta que r? */
    private boolean fits(Reading r, Frame f, List<Card> cards) {
        if (cards.isEmpty()) return r.unknownArt && present(f);
        if (!r.unknownArt) return meet(cards, r.cards);
        Card c = r.evidence.card();
        return c == null || cards.contains(c);
    }

    /** O que ler neste quadro, ou null se não vale a pena. Chamar antes de {@link #onFrame}. */
    Request request(Frame f, double now) {
        if (!ocrOk || paused) return null;
        // Tremendo sem parar, tentar ler assim mesmo é melhor do que não ler nada.
        if (f.look.moving && (reading == null || reading.unknownArt || reading.moving < 2)) return null;
        List<Card> cards = possible(f);
        if (stillSaved(f, cards, now)) return null;
        if (chosen != null) return cards.isEmpty() && !present(f) ? null : new Request(Collections.singletonList(chosen), false, false);
        if (reading != null && fits(reading, f, cards)) {
            Evidence e = reading.evidence;
            Card c = e.card();
            Set<Card> all = new LinkedHashSet<>(cards);
            if (c != null) all.add(c);
            else all.addAll(reading.cards);
            // O código e o texto ficam na metade de baixo; o resto só é lido se eles não bastarem.
            boolean whole = reading.unknownArt || c == null || e.foreign(c) != null || e.reads >= 2;
            boolean codeOnly = c != null && e.foreign(c) == null && e.key(c) == null && e.readFor(c) && e.language(c, null) != null;
            return new Request(new ArrayList<>(all), whole, codeOnly);
        }
        if (!cards.isEmpty()) return new Request(cards, cards.size() > 1, false);
        return present(f) && troubleSince >= 0 && now - troubleSince >= params.tempoDesconhecida
                ? new Request(cards, true, false) : null;
    }

    /** text: o que foi lido neste quadro, ou null se nada foi lido. */
    void onFrame(Frame f, CardText text, double now) {
        List<Card> cards = possible(f);
        if (!cards.isEmpty()) lastKnown = now;
        if (saved != null && now - lastPresent > 0.7) saved.stayed = false;
        if (present(f)) lastPresent = now;
        noteTrouble(f, cards, now);
        if (stillSaved(f, cards, now)) {
            saved.seen = now;
            reading = rival = null;
            return;
        }
        if (chosen != null) {
            if (f.look.moving || (cards.isEmpty() && !present(f))) return; // ainda não apareceu
            reading = new Reading(cards.isEmpty());
            reading.evidence.chosen(chosen);
            reading.cards.addAll(cards);
            reading.votes = params.votos;
            chosen = null;
            if (cards.isEmpty()) replay();
        }
        if (reading == null) {
            if (cards.isEmpty() && text == null) return;
            reading = new Reading(cards.isEmpty());
            if (cards.isEmpty()) replay();
        } else if (!fits(reading, f, cards)) {
            if (cards.isEmpty()) return; // quadro ruim: espera o próximo
            // Outra carta na moldura. Um quadro só pode ser engano.
            if (rival == null || !fits(rival, f, cards)) rival = new Reading(false);
            rival.add(f, cards, text, now);
            if (!rival.confirmed()) return;
            Reading next = rival;
            if (state() == State.LENDO) save(now, "a carta foi trocada antes de o código ser lido");
            reading = next;
            rival = null;
            evaluate(now);
            return;
        }
        rival = null;
        reading.add(f, cards, text, now);
        if (reading.unknownArt && reading.moving >= 3) reading = null; // a carta está sendo trocada
        else evaluate(now);
    }

    /** Junta à leitura que começa os quadros em que a carta já estava ali, sem ser reconhecida. */
    private void replay() {
        for (Seen s : seen) reading.look(s.f);
    }

    private void evaluate(double now) {
        if (!reading.confirmed()) return;
        Card c = reading.evidence.card();
        if (reading.unknownArt && saved != null && saved.stayed && saved.cards.contains(c)) {
            saved.seen = now; // é a carta que acabou de ser salva, vista de um ângulo pior
            reading = null;
            return;
        }
        reading.deadline = Math.min(reading.deadline, now + (ocrOk ? params.tempoLeitura : 0)); // o leitor pode parar no meio
        if (complete(c, now)) save(now, "");
        else if (now >= reading.deadline) save(now, "");
    }

    /** Não há mais o que ler: carta, edição e idioma decididos. */
    private boolean complete(Card c, double now) {
        if (c == null) return false;
        Evidence e = reading.evidence;
        String key = e.key(c);
        Language language = e.language(c, key);
        if (key == null) return language != null && e.unknownCode() != null;
        if (reading.keySince < 0) reading.keySince = now;
        return (language != null && e.editions(c, key, language).size() == 1) || now - reading.keySince >= params.tempoIdioma;
    }

    /** Passa o tempo, mesmo sem quadros novos. */
    public void tick(double now) {
        if (now - lastPresent > 1) {
            troubleSince = -1;
            seen.clear();
        }
        if (chosen != null && now >= chosenUntil) saveChosen(now, "a carta não apareceu na câmera");
        if (reading != null || chosen != null || troubleSince >= 0) lastWork = now;
        if (reading == null) return;
        if (now - reading.seen > params.tempoSaida) {
            if (state() == State.LENDO) save(now, "a carta saiu da frente da câmera antes de o código ser lido");
            reading = null;
        } else if (now >= reading.deadline) save(now, "");
    }

    /** Há tantos segundos nada de novo aparece: a câmera está vazia, ou continua ali a carta já salva. */
    public boolean idle(double now, double seconds) {
        return now - lastWork > seconds;
    }

    // ------------------------------------------------------------------ salvar

    /** Salva o que se sabe da carta. cause: por que a leitura foi interrompida ("" = não foi). */
    private void save(double now, String cause) {
        Reading r = reading;
        Evidence e = r.evidence;
        Card c = e.card();
        List<Card> tied = c == null ? e.tied() : Collections.singletonList(c);
        if (c == null && tied.size() == 1) c = tied.get(0);
        List<String> notes = new ArrayList<>();
        Entry row;
        String maybe = null;
        if (c == null) {
            List<String> names = new ArrayList<>();
            for (Card t : tied) names.add(t.name);
            Language l = e.language(null, null);
            row = new Entry(0, Entry.choice(names), l == null ? "" : l.label, "", "");
            notes.add("Estas cartas têm a mesma arte, e não li o nome nem o código: " + because(r, cause) + ".");
        } else {
            String key = e.key(c);
            Language l = e.language(c, key);
            List<Edition> eds = key == null ? Collections.emptyList() : e.editions(c, key, l);
            row = rules.build(c, eds, e.letters(c, key, l), l);
            if (key == null) {
                CodeReader.Reading other = e.foreign(c);
                String code = other != null ? other.code() : e.unknownCode();
                if (code != null) {
                    row = row.withEdition(Entry.edition(code, cat.setName(code.substring(0, code.indexOf('-')))));
                    notes.add(other != null ? "O código " + code + " é de " + other.card.name + " na base. Confira."
                            : "O código " + code + " não está na base. Confira.");
                } else {
                    maybe = e.maybe(c);
                    notes.add(sentence(because(r, cause)));
                }
            }
            if (l == null) notes.add(e.hasText() ? "O texto lido não bastou para saber o idioma." : "Não li o texto da carta, que mostraria o idioma.");
        }
        try {
            row = store.add(row);
            error = "";
        } catch (IOException x) {
            row = store.lastOfSession(); // está na coleção; a próxima gravação tenta de novo
            error = "Não consegui gravar a coleção: " + x.getMessage();
        }
        lastWork = now;
        last = new Last(row, r.image, Collections.unmodifiableList(notes), maybe);
        Set<Card> there = new LinkedHashSet<>(r.cards); // o que a arte aponta, mesmo que o texto tenha corrigido
        there.addAll(tied);
        saved = new Saved(there, r.hash, now);
        saves++;
        log("SALVA " + row + " | arte " + num(r.bestDist) + (r.unknownArt ? " (desconhecida)" : "") + " | " + e.describe());
        if (r.unknownArt && c != null && r.steady && e.readFor(c)) {
            learner.learn(c, r.hash);
            log("ARTE APRENDIDA " + c.name);
        }
        reading = rival = null;
        troubleSince = -1;
        seen.clear();
    }

    /** Por que o código não foi lido. */
    private String because(Reading r, String cause) {
        Evidence e = r.evidence;
        if (!ocrOk) return "o leitor de texto não está funcionando neste celular";
        if (e.reads == 0) return cause.isEmpty() ? "a imagem ficou tremida" : cause;
        if (e.blank == e.reads) return "o texto estava ilegível (aproxime a carta, toque nela para focar e evite reflexo)";
        String other = e.anyUnknownCode();
        if (other != null) return "li " + other + ", que não é um código desta carta";
        return cause.isEmpty() ? "o código ficou ilegível" : cause;
    }

    private static String sentence(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1) + ".";
    }

    // ------------------------------------------------------------------ ações da pessoa

    public void skip(double now) {
        if (chosen != null) saveChosen(now, "você tocou em Salvar já");
        else if (state() == State.LENDO) save(now, "você tocou em Salvar já");
    }

    /**
     * A pessoa disse qual é a carta que ia ser lida. Espera ela estar na câmera para ler o código e o
     * idioma (e aprender a arte); se não aparecer, entra na coleção só com o nome.
     */
    public void pick(Card c, double now) {
        reading = rival = null;
        chosen = c;
        chosenUntil = now + params.tempoIndicada;
    }

    private void saveChosen(double now, String cause) {
        Card c = chosen;
        chosen = null;
        add(c, Collections.singletonList(sentence(cause)));
    }

    /** Põe na coleção uma carta indicada pela pessoa, sem esperar por ela na câmera. */
    public void add(Card c) {
        add(c, Collections.emptyList());
    }

    private void add(Card c, List<String> notes) {
        keep(rules.build(c, Collections.emptyList(), "", null), null, notes);
        saves++;
    }

    /** Mais uma cópia da última carta salva. */
    public void again(double now) {
        Entry e = last == null ? null : store.get(last.entry.id);
        if (e == null) return;
        keep(e, last.image, Collections.emptyList());
        int n = 0;
        for (Entry x : store.entries()) if (x.sameData(e)) n++;
        flash("Mais uma cópia de " + e.name + ": " + n + " iguais na coleção.", now);
    }

    private void keep(Entry e, Object image, List<String> notes) {
        try {
            e = store.add(e);
            error = "";
        } catch (IOException x) {
            e = store.lastOfSession();
            error = "Não consegui gravar a coleção: " + x.getMessage();
        }
        last = new Last(e, image, notes, null);
    }

    /** Tira da coleção a última carta acrescentada nesta sessão. */
    public void undo(double now) {
        Entry e = store.lastOfSession();
        if (e != null) remove(e, now);
    }

    public void remove(Entry e, double now) {
        try {
            store.remove(Collections.singletonList(e.id));
            error = "";
        } catch (IOException x) {
            error = "Não consegui gravar a coleção: " + x.getMessage();
        }
        flash("Removida: " + e.name + ". Para escanear de novo, tire e recoloque a carta.", now);
        if (last == null || last.entry.id != e.id) return;
        Entry before = store.lastOfSession();
        last = before == null ? null : new Last(before, null, Collections.emptyList(), null);
    }

    /** A pergunta em aberto sobre a última carta salva, com a edição que quase foi lida em primeiro. */
    public EntryRules.Question question() {
        Entry e = last == null ? null : store.get(last.entry.id);
        if (e == null) return null;
        EntryRules.Question q = rules.question(e);
        if (q == null || q.field != EntryRules.Field.EDICAO || last.maybe == null) return q;
        for (int i = 1; i < q.options.size(); i++)
            if (last.maybe.equals(EntryRules.keyOf(q.answers.get(i).code()))) return q.first(i);
        return q;
    }

    /** As cartas que lembram a que está na câmera, da mais parecida à menos: sugestões para a busca pelo nome. */
    public List<Card> guesses() {
        Set<Card> out = new LinkedHashSet<>();
        if (reading != null) {
            for (Card c : reading.evidence.ranked()) if (reading.evidence.readFor(c)) out.add(c);
            if (reading.cards.size() > 1) out.addAll(reading.cards);
        }
        Frame best = clearest();
        if (best != null) for (ArtMatcher.Near n : best.art.ranking) if (n.dist <= params.perto) out.add(n.card);
        List<Card> list = new ArrayList<>(out);
        return list.subList(0, Math.min(GROUP, list.size()));
    }

    public void flash(String text, double now) {
        message = text;
        messageUntil = now + 4;
    }

    public String message(double now) {
        return now < messageUntil ? message : "";
    }

    public String error() {
        return error;
    }

    // ------------------------------------------------------------------ o que mostrar

    public Status status(double now) {
        if (paused) return new Status("Pausado", Tone.CINZA);
        if (chosen != null) return new Status("Mostre " + chosen.name + " para eu ler o código", Tone.AMBAR);
        State s = state();
        if (s == State.LENDO) {
            Card c = reading.evidence.card();
            if (c == null) return new Status("Cartas de arte igual: lendo o nome…", Tone.AMBAR);
            return new Status("Lendo o código de " + c.name + "…", Tone.AMBAR);
        }
        if (s == State.CONFIRMANDO) return new Status("Identificando…", Tone.AZUL);
        if (saved != null && now - saved.seen < params.tempoSaida) return new Status("Salva! Coloque a próxima.", Tone.VERDE);
        if (!difficulty(now).isEmpty()) return new Status("Não reconheci a carta", Tone.VERMELHO);
        return new Status("Encaixe a carta na moldura", Tone.NEUTRO);
    }

    /** A dificuldade do momento e o que fazer ("" = nenhuma). */
    public String difficulty(double now) {
        if (paused) return "";
        if (chosen != null) return "Sem a carta por perto? Salve só o nome e escolha a edição depois.";
        if (state() == State.LENDO) {
            Evidence e = reading.evidence;
            Card c = e.card();
            if (c != null && e.key(c) != null) return "";
            if (reading.moving > 1) return "Imagem tremida. Segure o celular e a carta parados.";
            if (e.reads < 2) return "";
            if (e.blank == e.reads) return "Não consigo ler o texto. Aproxime, toque na carta para focar e evite reflexo.";
            CodeReader.Reading o = c == null ? null : e.foreign(c);
            if (o != null) return "A arte é de " + c.name + ", mas o código " + o.code() + " é de " + o.card.name + ". Conferindo o nome.";
            return "Ainda não li o código, logo abaixo da arte. Deixe-o em foco e sem reflexo.";
        }
        if (state() != State.PRONTO || troubleSince < 0) return "";
        if (now - troubleSince < params.tempoDificuldade || now - lastKnown < params.tempoDificuldade) return "";
        return artTrouble();
    }

    /** Guarda os quadros em que havia algo na moldura sem a carta ser reconhecida. */
    private void noteTrouble(Frame f, List<Card> cards, double now) {
        if (!cards.isEmpty() || (chosen == null && state() == State.LENDO)) {
            troubleSince = -1;
            seen.clear();
            return;
        }
        if (!present(f)) return;
        if (troubleSince < 0) troubleSince = now;
        seen.addLast(new Seen(now, f));
        while (now - seen.peekFirst().t > 2) seen.removeFirst();
    }

    /** O quadro sem tremor em que a arte mais se pareceu com alguma da base. */
    private Frame clearest() {
        Frame best = null;
        for (Seen s : seen) if (!s.f.look.moving && (best == null || s.f.art.dist() < best.art.dist())) best = s.f;
        return best;
    }

    private String artTrouble() {
        Frame best = clearest();
        int n = 0, moving = 0, dark = 0, glare = 0, blurry = 0;
        for (Seen s : seen) {
            n++;
            if (s.f.look.moving) moving++;
            if (s.f.look.dark) dark++;
            if (s.f.look.glare) glare++;
            if (s.f.look.blurry) blurry++;
        }
        if (n == 0) return "";
        if (moving * 2 > n || best == null) return "Imagem tremida. Segure o celular e a carta parados.";
        String like = best.art.dist() <= params.perto ? " A arte lembra a de " + best.art.ranking.get(0).card.name + "." : "";
        if (dark * 2 > n) return "Está escuro. Ligue a lanterna." + like;
        if (glare * 2 > n) return "Há reflexo sobre a arte. Incline um pouco a carta." + like;
        if (blurry * 2 > n) return "Fora de foco. Toque na carta para focar." + like;
        if (reading != null && reading.evidence.reads >= 2 && reading.evidence.blank < reading.evidence.reads)
            return "Não conheço esta arte, e o nome e o código não bastaram. Toque em Buscar e diga qual é a carta." + like;
        return "Não conheço esta arte. Deixe a carta inteira na moldura, com o nome e o código nítidos." + like;
    }

    // ------------------------------------------------------------------ diário, para diagnóstico

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }

    public void log(String what) {
        journal.addLast(LocalTime.now().withNano(0) + " " + what);
        if (journal.size() > 200) journal.removeFirst();
    }

    /** O que aconteceu nas últimas leituras, da mais antiga à mais nova. Só fica na memória. */
    public List<String> journal() {
        return new ArrayList<>(journal);
    }
}
