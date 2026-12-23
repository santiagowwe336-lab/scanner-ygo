package app.ygoscanner;

import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.StringRes;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import org.json.JSONException;

import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import app.ygoscanner.core.CollectionStore;
import app.ygoscanner.core.Entry;
import app.ygoscanner.core.Pace;
import app.ygoscanner.core.PriceBook;

/**
 * Busca no MYP Cards o valor das cartas da coleção, uma consulta por vez, enquanto alguma tela mostra os
 * valores. A carta que acabou de ser escaneada passa na frente; depois vão as que ainda não têm preço e, por
 * fim, as de preço velho.
 */
final class Prices {
    /** Por que as consultas pararam. */
    enum Trouble {
        NENHUM(R.string.price_searching, 0),
        SEM_INTERNET(R.string.price_offline, R.string.prices_offline),
        MUITAS_CONSULTAS(R.string.price_limited, R.string.prices_limited),
        RECUSADO(R.string.price_no_answer, R.string.prices_refused),
        SEM_RESPOSTA(R.string.price_no_answer, R.string.prices_no_answer);

        /** O que dizer de uma carta sem valor, e da coleção. */
        @StringRes
        final int one, all;

        Trouble(@StringRes int one, @StringRes int all) {
            this.one = one;
            this.all = all;
        }
    }

    /** Como estão os valores, num instante. */
    static final class State {
        final PriceBook.Plan plan;
        final Trouble trouble;
        /** O MYP reconheceu a chave de acesso; null se não há uma, ou se ela ainda não foi usada. */
        final Boolean keyAccepted;
        /** Consultas por minuto. */
        final int limit;

        State(PriceBook.Plan plan, Trouble trouble, Boolean keyAccepted, int limit) {
            this.plan = plan;
            this.trouble = trouble;
            this.keyAccepted = keyAccepted;
            this.limit = limit;
        }

        /** Minutos até tudo estar em dia, com tantas consultas por minuto. */
        int minutes(int limit) {
            return (int) Math.ceil((plan.missing + plan.old) * 1.15 / limit);
        }
    }

    /** Milissegundos até olhar de novo se a internet voltou, e a idade mínima para a pessoa pedir outro preço. */
    private static final long RECHECK = 5000, HOUR = 60 * 60 * 1000;

    final PriceBook book;
    private final CollectionStore store;
    private final Myp.Web web;
    /** O MYP conta o limite de cada tipo de consulta à parte: a dos anúncios e a do preço médio. */
    private final Pace ads = new Pace(), averages = new Pace();
    private final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "precos"));
    private final MutableLiveData<State> states = new MutableLiveData<State>() {
        @Override
        protected void onActive() {
            watched = true;
            wake();
        }

        @Override
        protected void onInactive() {
            watched = false;
        }
    };

    private volatile boolean on, watched;
    private volatile String key;
    /** A carta aberta em Editar, com as correções ainda não salvas; null se não há. */
    private volatile Entry edited;
    /** Preços anteriores a este momento são consultados de novo, porque a pessoa pediu. */
    private volatile long refreshed;
    private volatile Boolean keyAccepted;
    /** Só na thread das consultas: por que pararam, e as que deram errado. */
    private Trouble trouble = Trouble.NENHUM;
    private final Set<String> failed = new HashSet<>();
    private ScheduledFuture<?> next;
    private int wakes;

    Prices(PriceBook book, CollectionStore store, Myp.Web web, boolean on, String key) {
        this.book = book;
        this.store = store;
        this.web = web;
        this.key = key;
        store.listener = this::wake;
        turn(on);
    }

    /** Muda a cada preço que chega e a cada mudança na coleção; null com a busca desligada. */
    LiveData<State> states() {
        return states;
    }

    boolean on() {
        return on;
    }

    /** Liga ou desliga a busca, os valores nas telas e a coluna da planilha. */
    void turn(boolean on) {
        this.on = on;
        store.values = on ? book::cell : null;
        wake();
    }

    /** A chave de acesso da pessoa, ou "". */
    void use(String key) {
        this.key = key;
        keyAccepted = null;
        ads.reset();
        averages.reset();
        wake();
    }

    /** A pessoa está editando esta carta, que pode nem estar na coleção; null = terminou. */
    void editing(Entry e) {
        edited = e;
        if (e != null) wake();
    }

    /** Consulta de novo todos os preços com mais de uma hora. Devolve se há algum. */
    boolean refresh() {
        refreshed = System.currentTimeMillis() - HOUR;
        boolean any = !book.plan(store.entries(), Collections.emptySet(), null, refreshed, Collections.emptySet()).done();
        ads.retry();
        averages.retry();
        wake();
        return any;
    }

    // ------------------------------------------------------------------ a fila

    /** Algo mudou: vê já o que falta consultar. */
    synchronized void wake() {
        wakes++;
        schedule(0);
    }

    private void schedule(long millis) {
        if (next != null) next.cancel(false);
        next = thread.schedule(this::step, millis, TimeUnit.MILLISECONDS);
    }

    private void step() {
        int seen;
        synchronized (this) {
            seen = wakes;
        }
        long wait;
        try {
            wait = work();
        } catch (RuntimeException e) {
            Log.e(App.TAG, "preços", e);
            wait = -1;
        }
        synchronized (this) {
            if (wait >= 0 && seen == wakes) schedule(wait);
        }
    }

    /** Faz no máximo uma consulta. Devolve em quantos milissegundos continuar, ou -1 = só quando algo mudar. */
    private long work() {
        if (!on) states.postValue(null);
        if (!on || !watched) return -1;
        PriceBook.Plan plan = book.plan(store.entries(), store.added(), edited,
                Math.max(refreshed, System.currentTimeMillis() - PriceBook.FRESH), failed);
        if (plan.done()) return tell(plan, Trouble.NENHUM, -1);
        if (!web.online()) return tell(plan, Trouble.SEM_INTERNET, RECHECK);
        long one = wait(ads, plan.next, plan.urgent), other = wait(averages, plan.average, plan.averageUrgent);
        // Podendo as duas, primeiro os anúncios; mas uma consulta que já falhou não passa na frente da outra fila.
        boolean average = other < one || other == one && failed.contains(plan.next) && !failed.contains(plan.average);
        long wait = Math.min(one, other);
        tell(plan, trouble, wait);
        if (wait > 0) return wait;
        trouble = average ? ask(averages, plan.average) : ask(ads, plan.next);
        return 0;
    }

    private static long wait(Pace pace, String question, boolean urgent) {
        return question == null ? Long.MAX_VALUE : (long) Math.ceil(pace.wait(seconds(), urgent) * 1000);
    }

    private long tell(PriceBook.Plan plan, Trouble trouble, long wait) {
        states.postValue(new State(plan, trouble, keyAccepted, ads.limit()));
        return wait;
    }

    /** Um relógio que não para com o celular dormindo: o do MYP também não para. */
    private static double seconds() {
        return SystemClock.elapsedRealtime() / 1000.0;
    }

    private Trouble ask(Pace pace, String question) {
        String key = this.key;
        try {
            Myp.Reply r = web.get(Myp.url(question), key);
            if (r.status == 429) {
                pace.tooMany(seconds());
                return Trouble.MUITAS_CONSULTAS;
            }
            if (r.status == 401 || r.status == 403) {
                ads.refused(seconds());
                averages.refused(seconds());
                return Trouble.RECUSADO;
            }
            List<PriceBook.Product> products = Myp.products(r);
            pace.answered(seconds(), r.limit, r.left);
            keyAccepted = key.isEmpty() ? null : (Boolean) r.keyed;
            book.put(question, System.currentTimeMillis(), products);
            failed.remove(question);
            return Trouble.NENHUM;
        } catch (IOException | JSONException | RuntimeException e) { // SecurityException, se o celular nega a internet ao app
            Log.w(App.TAG, "preços: " + question, e);
            failed.add(question);
            ads.failed(seconds());
            averages.failed(seconds());
            return Trouble.SEM_RESPOSTA;
        }
    }
}
