package app.ygoscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.lifecycle.Observer;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;

import app.ygoscanner.core.PriceBook;

/** A fila das consultas de preço: a ordem, os limites do MYP Cards e o que fazer quando ele não responde. */
public class PricesTest extends ScreenTest {
    private static final long MINUTE = 60_000;

    private Prices prices;
    private Prices.State state;
    private final Observer<Prices.State> screen = s -> state = s;

    /** Uma coleção já guardada: Chiron, Mirror Force e Utopia, da mais antiga à mais nova. */
    private void start() throws Exception {
        myp.stock();
        load();
        prices = library.prices;
        library.store.bring(Arrays.asList(card(FakeMyp.CHIRON, "SGX1-PTC05"), card(FakeMyp.MIRROR, "MRD-EN138"), card(FakeMyp.UTOPIA, "YS11-EN041")), false);
    }

    /** Uma tela que mostra valores está aberta. */
    private void watch() {
        prices.states().observeForever(screen);
    }

    private void leave() {
        prices.states().removeObserver(screen);
    }

    private void done() throws Exception {
        until("todos os preços", () -> state != null && state.plan.done());
    }

    private void trouble(Prices.Trouble t) throws Exception {
        until(t.name(), () -> state != null && state.trouble == t);
    }

    /** Dá tempo à fila de fazer algo que não devia. */
    private void nothingElse(int asked) throws Exception {
        prices.wake();
        Thread.sleep(120);
        assertEquals(myp.asked.toString(), asked, myp.asked.size());
    }

    private String sheet() {
        return new String(library.store.sheet(), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ o que consultar, e quando

    @Test
    public void theCardJustScannedGoesFirst() throws Exception {
        start();
        library.store.add(card(FakeMyp.ASH, "RA01-PT008"));
        library.store.add(card(FakeMyp.CHIRON, "SGX1-PTC05")); // a segunda cópia não custa outra consulta
        nothingElse(0); // nenhuma tela mostra valores
        watch();
        done();
        assertEquals(Arrays.asList(FakeMyp.CHIRON, FakeMyp.ASH, FakeMyp.UTOPIA, FakeMyp.MIRROR), new ArrayList<>(myp.asked));
        PriceBook.Sum sum = state.plan.sum;
        assertEquals("duas de 1,25 e uma de 3,40", 590, sum.cents);
        assertEquals("Ash sem a raridade, Mirror Force original ou reimpressão", 2, sum.open);
        nothingElse(4);
    }

    @Test
    public void theCardBeingEditedGoesBeforeAll() throws Exception {
        start();
        prices.editing(card(FakeMyp.BLUE));
        watch();
        done();
        assertEquals("ela nem está na coleção", FakeMyp.BLUE, myp.asked.get(0));
        prices.editing(null);
    }

    @Test
    public void stopsWithTheScreenAndGoesOnWithAnother() throws Exception {
        start();
        watch();
        done();
        leave();
        library.store.add(card(FakeMyp.ASH, "RA01-PT008"));
        nothingElse(3);
        watch();
        until("a quarta", () -> myp.asked.size() == 4 && state.plan.done());
    }

    @Test
    public void turnedOffAsksNothingAndLeavesTheSheetAsItWas() throws Exception {
        App.get().prefs().edit().putBoolean(App.PRICES, false).apply();
        start();
        watch();
        nothingElse(0);
        assertNull(state);
        assertTrue(sheet(), sheet().startsWith("\uFEFFnome;idioma;edicao;raridade\r\n"));
        prices.turn(true);
        done();
        assertTrue(sheet(), sheet().startsWith("\uFEFFnome;idioma;edicao;raridade;valor_myp\r\n"));
        assertTrue(sheet(), sheet().contains(";Common;1,25\r\n"));
        prices.turn(false);
        until("os valores sumirem", () -> state == null);
        library.store.add(card(FakeMyp.ASH, "RA01-PT008"));
        nothingElse(3);
    }

    @Test
    public void updatesOnlyWhatIsNotFresh() throws Exception {
        savePrice(FakeMyp.CHIRON, 2 * MINUTE * 60, "sgx1-enc05", "PT\tCommon\t700");
        savePrice(FakeMyp.MIRROR, 8 * MINUTE * 60 * 24, "mrd-en138", "EN\tUltra Rare\t9999");
        start();
        watch();
        done();
        assertEquals("a de Chiron é de duas horas atrás: ainda serve", Arrays.asList(FakeMyp.UTOPIA, FakeMyp.MIRROR), myp.asked);
        assertEquals(1040, state.plan.sum.cents);
        assertTrue("a pessoa pediu", prices.refresh());
        until("a de Chiron", () -> state.plan.sum.cents == 465 && state.plan.done());
        assertEquals(3, myp.asked.size());
        assertFalse(prices.refresh());
        assertEquals("a de Utopia e a nova de Chiron", 2, myp.averages.size());
        nothingElse(3);
    }

    // ------------------------------------------------------------------ quando algo dá errado

    @Test
    public void waitsAMinuteAfterTooManyRequests() throws Exception {
        start();
        myp.status = 429;
        watch();
        trouble(Prices.Trouble.MUITAS_CONSULTAS);
        nothingElse(1);
        prices.refresh();
        nothingElse(1); // insistir não fura o limite
        myp.status = 200;
        pass(61_000);
        prices.wake();
        done();
        assertEquals(Prices.Trouble.NENHUM, state.trouble);
    }

    @Test
    public void refusedLeavesTheSiteAlone() throws Exception {
        start();
        myp.status = 403;
        watch();
        trouble(Prices.Trouble.RECUSADO);
        pass(29 * MINUTE);
        nothingElse(1);
        myp.status = 200;
        pass(2 * MINUTE);
        prices.wake();
        done();
    }

    @Test
    public void aStrangeAnswerIsNotAPriceNorHoldsTheOthers() throws Exception {
        start();
        myp.answer(FakeMyp.UTOPIA, "<html>em manutenção</html>");
        watch();
        trouble(Prices.Trouble.SEM_RESPOSTA);
        assertEquals("nada foi concluído da resposta", 3, state.plan.sum.waiting);
        nothingElse(1);
        pass(11_000);
        prices.wake();
        until("as outras", () -> state.plan.missing == 1 && state.trouble == Prices.Trouble.SEM_RESPOSTA);
        assertEquals(Arrays.asList(FakeMyp.UTOPIA, FakeMyp.MIRROR, FakeMyp.CHIRON, FakeMyp.UTOPIA), new ArrayList<>(myp.asked));
        assertEquals(125, state.plan.sum.cents);
        myp.stock();
        pass(11_000);
        prices.wake();
        done();
        assertEquals(465, state.plan.sum.cents);
        assertEquals(Prices.Trouble.NENHUM, state.trouble);
    }

    @Test
    public void waitsForTheInternet() throws Exception {
        start();
        myp.online = false;
        watch();
        trouble(Prices.Trouble.SEM_INTERNET);
        nothingElse(0);
        myp.online = true;
        prices.wake();
        done();
        assertEquals(3, myp.asked.size());
    }

    // ------------------------------------------------------------------ chave de acesso

    @Test
    public void usesTheKeyAndSaysIfItIsGood() throws Exception {
        App.get().setMypKey("chave-errada-1");
        start();
        watch();
        done();
        assertEquals("chave-errada-1", myp.key);
        assertEquals(false, state.keyAccepted);
        prices.use(FakeMyp.KEY);
        library.store.add(card(FakeMyp.ASH, "RA01-PT008"));
        until("a chave ser usada", () -> Boolean.TRUE.equals(state.keyAccepted));
        assertEquals(FakeMyp.KEY, myp.key);
        prices.use("");
        library.store.add(card("Dark Hole", "BLMR-EN086"));
        until("a consulta sem chave", () -> myp.key.isEmpty() && state.keyAccepted == null && state.plan.done());
    }
}
