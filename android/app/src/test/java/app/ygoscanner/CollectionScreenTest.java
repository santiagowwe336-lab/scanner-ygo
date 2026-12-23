package app.ygoscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;
import static app.ygoscanner.FakeMyp.money;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.view.View;

import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.util.ReflectionHelpers;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import app.ygoscanner.core.CollectionStore;
import app.ygoscanner.core.Entry;

/** A tela da coleção: conferir, corrigir várias de uma vez, excluir, trazer e levar a planilha. */
public class CollectionScreenTest extends ScreenTest {
    private static final String ASH = FakeMyp.ASH, CHIRON = FakeMyp.CHIRON, UTOPIA = FakeMyp.UTOPIA, MIRROR = FakeMyp.MIRROR, BLUE = FakeMyp.BLUE;
    private ActivityController<CollectionActivity> screen;
    private CollectionActivity a;

    /** A coleção de exemplo: duas completas e três a conferir. */
    private List<Entry> sample() {
        return Arrays.asList(card(CHIRON, "SGX1-PTC05"), card(ASH, "RA01-PT008"), card(MIRROR, "MRD-EN138"),
                card(BLUE).withLanguage("Português"), card(UTOPIA, "YS11-EN041"));
    }

    private void open(List<Entry> rows) throws Exception {
        myp.stock();
        library.store.bring(rows, false);
        screen = Robolectric.buildActivity(CollectionActivity.class).setup();
        ready();
    }

    private void ready() throws Exception {
        a = screen.get();
        bars(a);
        settle();
    }

    private CollectionAdapter list() {
        ConcatAdapter all = (ConcatAdapter) ((RecyclerView) a.findViewById(R.id.list)).getAdapter();
        return (CollectionAdapter) all.getAdapters().get(1); // antes dela vem o total
    }

    /** Espera a lista mostrar exatamente estas cartas, nesta ordem. */
    private void shows(String... names) throws Exception {
        List<String> want = Arrays.asList(names);
        until("a lista mostrar " + want, () -> {
            List<String> got = new ArrayList<>();
            for (Entry e : list().getCurrentList()) got.add(e.name);
            return got.equals(want);
        });
        settle();
    }

    private void menu(int id) throws Exception {
        assertTrue(((com.google.android.material.appbar.MaterialToolbar) a.findViewById(R.id.toolbar)).getMenu().performIdentifierAction(id, 0));
        settle();
    }

    /** Segura a primeira carta e toca nas outras. */
    private void select(String first, String... more) throws Exception {
        View v = find(first);
        while (!v.isLongClickable()) v = (View) v.getParent();
        v.performLongClick();
        settle();
        for (String s : more) tap(s);
    }

    private Entry row(int i) {
        return library.store.entries().get(i);
    }

    /** O FileProvider compara caminhos com "/" e não acha o arquivo quando o teste roda no Windows. */
    private static void providerOnWindows() throws Exception {
        Class<?> strategy = Class.forName("androidx.core.content.FileProvider$PathStrategy");
        Object ours = Proxy.newProxyInstance(strategy.getClassLoader(), new Class<?>[]{strategy}, (p, method, args) ->
                Uri.parse("content://app.ygoscanner.files/" + ((File) args[0]).getName()));
        Map<String, Object> cache = ReflectionHelpers.getStaticField(FileProvider.class, "sCache");
        cache.put("app.ygoscanner.files", ours);
    }

    // ------------------------------------------------------------------ achar

    @Test
    public void filtersAndSorts() throws Exception {
        load();
        open(sample());
        shows(UTOPIA, BLUE, MIRROR, ASH, CHIRON);
        assertSees("Todas (5)");
        assertSees("A conferir (3)");
        shot(a, "colecao");
        type("ra01");
        shows(ASH);
        type("olhos azuis");
        shows(BLUE);
        type("nada disso");
        shows();
        assertSees("Nenhuma carta com “nada disso”.");
        type("");
        menu(R.id.sort);
        tap("Nome");
        shows(ASH, BLUE, CHIRON, MIRROR, UTOPIA);
        assertEquals("a ordem fica para a próxima vez", 2, App.get().prefs().getInt(App.SORT, -1));
    }

    // ------------------------------------------------------------------ valor

    private void sees(String what, String text) throws Exception {
        until(what, () -> sees(text));
    }

    @Test
    public void showsWhatTheCardsAreWorth() throws Exception {
        load();
        List<Entry> rows = new ArrayList<>(sample());
        rows.add(card("Dark Hole", "BLMR-EN086")); // ninguém anuncia
        rows.add(library.rules.withLanguage(card(UTOPIA, "YS11-EN041"), app.ygoscanner.core.Language.PT));
        myp.online = false;
        open(rows);
        sees("o aviso", "Sem internet. Os valores que faltam vêm quando ela voltar.");
        assertSees("a buscar");
        shot(a, "colecao_sem_internet");
        myp.online = true;
        library.prices.wake();
        sees("a soma", money("8,05")); // 1,25 + 3,40 + 3,40
        assertSees("3 cartas, pelo preço médio" + FakeMyp.SOURCE);
        assertSees("Fora da soma: 1 sem anúncio, 3 a conferir.");
        assertSees("sem anúncio");
        assertSees("média em inglês");
        assertSees(money("22,90") + " a " + money("85,00")); // reimpressão ou original
        shot(a, "colecao_valor");
        tap("3 cartas, pelo preço médio" + FakeMyp.SOURCE);
        assertEquals("https://mypcards.com", shadowOf(a).getNextStartedActivity().getDataString());

        type("chiron");
        shows(CHIRON);
        sees("a soma das mostradas", "1 carta, pelo preço médio" + FakeMyp.SOURCE);
        type("mirror");
        shows(MIRROR);
        sees("sem soma, mas com a fonte dos preços à vista", "Menores preços" + FakeMyp.SOURCE);
        type("olhos azuis");
        shows(BLUE);
        assertFalse("sem a edição não há valor\n" + texts(), texts().contains("MYP"));
    }

    @Test
    public void sortsByValueOnlyWhenTheSearchEnds() throws Exception {
        savePrice(CHIRON, 2 * 60 * 60_000, "sgx1-enc05", "PT\tCommon\t90000");
        load();
        myp.turns = new java.util.concurrent.Semaphore(0);
        open(sample());
        menu(R.id.sort);
        tap("Valor, do maior ao menor");
        shows(CHIRON, UTOPIA, BLUE, MIRROR, ASH); // o único preço que já se tinha; as outras, na ordem da coleção
        myp.turns.release(3); // Utopia, Blue-Eyes e Mirror Force: falta Ash
        sees("o preço de Mirror Force", money("22,90") + " a " + money("85,00"));
        shows(CHIRON, UTOPIA, BLUE, MIRROR, ASH);
        myp.turns.release();
        shows(CHIRON, MIRROR, ASH, UTOPIA, BLUE);

        menu(R.id.update_values);
        sees("o aviso", "Atualizando os valores.");
        myp.turns.release();
        shows(MIRROR, ASH, UTOPIA, CHIRON, BLUE);
        assertSees(money("4,65"));
        menu(R.id.update_values);
        assertSees("Os valores têm menos de uma hora.");

        library.prices.turn(false);
        screen.recreate();
        ready();
        shows(UTOPIA, BLUE, MIRROR, ASH, CHIRON); // sem os valores, volta a ordem de sempre
        assertFalse(texts(), texts().contains("R$"));
        menu(R.id.sort);
        assertFalse(sees("Valor, do maior ao menor"));
    }

    @Test
    public void saysHowLongTheSearchTakes() throws Exception {
        load();
        myp.limit = 10;
        List<Entry> rows = new ArrayList<>();
        for (int i = 0; i < 90; i++) {
            app.ygoscanner.core.Catalog.Card c = library.catalog.cards.get(i * 100);
            rows.add(new Entry(0, c.name, "", "", "").withEdition("LOB-EN001"));
        }
        open(rows);
        until("a previsão", () -> texts().contains("Buscando o valor de "));
        shot(a, "colecao_buscando");
        assertTrue(texts(), texts().contains("cartas. Leva uns 11 min com o app aberto. Com uma chave de acesso gratuita, uns 2 min: veja em Ajustes."));
        menu(R.id.save_as);
        assertSees("Ainda há dados a conferir");
        assertTrue(texts(), texts().contains("cartas ainda estão sem o valor estimado, e vão assim para a planilha."));
    }

    // ------------------------------------------------------------------ conferir e corrigir

    @Test
    public void answersInTheListAndTakesItBack() throws Exception {
        load();
        open(sample());
        tap("A conferir (3)");
        shows(BLUE, MIRROR, ASH);
        shot(a, "colecao_conferir");
        tap("Original (2002)");
        shows(BLUE, ASH);
        assertEquals("MRD-EN138 (Metal Raiders)", row(2).edition);
        assertSees("Alterada: Mirror Force");
        shot(a, "colecao_desfazer");
        tap("Desfazer");
        shows(BLUE, MIRROR, ASH);
        assertTrue(Entry.isChoice(row(2).edition));

        tap("Quarter Century Secret Rare"); // as sete raridades estão à vista
        shows(BLUE, MIRROR);
        assertEquals("Quarter Century Secret Rare", row(1).rarity);
        assertSees("A conferir (2)");

        tap("Ver todas (" + library.rules.question(row(3)).options.size() + ")");
        type("sdk-p");
        assertSees("Edição de " + BLUE);
        shot(a, "colecao_todas_edicoes");
    }

    @Test
    public void typedCodeOfAnotherCard() throws Exception {
        load();
        open(sample());
        tap(CHIRON);
        tap("SGX1-PTC05");
        assertSees("Edição de Chiron the Mage");
        type("ra01-pt008");
        assertSees("RA01-PT008 é um código de " + ASH + ".");
        shot(a, "edicoes_outra_carta");
        tap("Trocar para esta carta, com o código RA01-PT008");
        assertSees("Florescer de Cinzas & Primavera Feliz");
        tap("Super Rare");
        shot(a, "editar_colecao");
        tap("Salvar");
        assertEquals(ASH + " | Português | RA01-PT008 (25th Anniversary Rarity Collection) | Super Rare", row(0).toString());

        tap(UTOPIA);
        tap("YS11-EN041");
        type("abcd-en123");
        assertSees("ABCD-EN123 não está na base para esta carta.");
        tap("Usar este código mesmo assim");
        assertSees("A base não tem a raridade desta edição.");
        tap("Outra raridade…");
        tap("Starlight Rare");
        tap("Salvar");
        assertEquals(UTOPIA + " | Inglês | ABCD-EN123 | Starlight Rare", row(4).toString());
    }

    @Test
    public void changesSeveralAtOnce() throws Exception {
        load();
        open(sample());
        select(UTOPIA, CHIRON);
        assertSees("2 cartas");
        shot(a, "colecao_selecao");
        menu(R.id.set_language);
        tap("Alemão");
        assertEquals("SGX1-DEC05 (Speed Duel GX: Duel Academy Box)", row(0).edition);
        assertEquals("Alemão", row(4).language);
        assertSees("2 cartas alteradas");
        assertFalse("a seleção termina", sees("2 cartas"));
        tap("Desfazer");
        assertEquals("SGX1-PTC05 (Speed Duel GX: Duel Academy Box)", row(0).edition);

        select(ASH);
        menu(R.id.set_rarity);
        tap("Collector's Rare");
        assertEquals("Collector's Rare", row(1).rarity);
    }

    @Test
    public void selectionSurvivesRecreation() throws Exception {
        load();
        open(sample());
        select(UTOPIA, CHIRON);
        screen.recreate();
        ready();
        assertSees("2 cartas");
        a.getOnBackPressedDispatcher().onBackPressed();
        settle();
        assertSees("Coleção");
        assertFalse(a.isFinishing());
    }

    @Test
    public void removesAndPutsBackInPlace() throws Exception {
        load();
        open(sample());
        String before = library.store.entries().toString();
        select(ASH, BLUE);
        menu(R.id.remove);
        shows(UTOPIA, MIRROR, CHIRON);
        assertSees("2 cartas excluídas");
        tap("Desfazer");
        shows(UTOPIA, BLUE, MIRROR, ASH, CHIRON);
        assertEquals(before, library.store.entries().toString());
    }

    // ------------------------------------------------------------------ levas e planilha

    /** Linhas que a versão 1.3 gravou: raridades fora do padrão, uma carta que mudou de nome. */
    @Test
    public void updatesTheCollectionOfVersion13() throws Exception {
        File csv = new File(folder(), "colecao.csv");
        Files.write(csv.toPath(), ("\uFEFFnome;idioma;edicao;raridade\r\n"
                + "7;;AST-091 (Ancient Sanctuary);Short Print\r\n"
                + "Performage Cup Tricker;Inglês;MZTM-EN052 (Maze of the Master);New\r\n"
                + "Synchro Blast Wave;Inglês;5DS1-EN021 (Starter Deck: Yu-Gi-Oh! 5D's);Common\r\n"
                + "Danger! Nessie!;Inglês;RA05-EN012 (Rarity Collection 5);PLatinum Secret Rare\r\n"
                + "Chaos Angel;Inglês;RA05-EN043 (Rarity Collection 5);PLatinum Secret Rare / Super Rare (escolha)\r\n")
                .getBytes(StandardCharsets.UTF_8));
        load();
        providerOnWindows();
        open(Collections.emptyList());
        assertRows("7 |  | AST-091 (Ancient Sanctuary) | Common",
                "Performage Cup Tricker | Inglês | MZTM-EN052 (Maze of the Master) | Rare",
                "Synch Blast Wave | Inglês | 5DS1-EN021 (Starter Deck: Yu-Gi-Oh! 5D's) | Common",
                "Danger! Nessie! | Inglês | RA05-EN012 (Rarity Collection 5) | Platinum Secret Rare",
                "Chaos Angel | Inglês | RA05-EN043 (Rarity Collection 5) | Platinum Secret Rare / Super Rare / Ultra Rare / Secret Rare"
                        + " / Ultimate Rare / Collector's Rare / Starlight Rare (escolha)");
        menu(R.id.share);
        tap("Continuar assim");
        assertEquals("a planilha que sai do app já está atualizada", library.store.entries().toString(),
                CollectionStore.readFile(csv).toString());
        assertFalse(new String(Files.readAllBytes(csv.toPath()), StandardCharsets.UTF_8).contains("PLatinum"));
        assertEquals("a de antes fica guardada", 1, library.store.copies().size());
    }

    @Test
    public void newBatchGoesToCopiesAndComesBack() throws Exception {
        load();
        open(sample());
        menu(R.id.new_batch);
        tap("Começar");
        shows();
        assertSees("A coleção está vazia.");
        shot(a, "colecao_vazia");
        menu(R.id.copies);
        List<String> names = new ArrayList<>();
        for (String line : texts().split("\n")) if (line.contains("Leva de ")) names.add(line.trim());
        assertEquals(1, names.size());
        assertTrue(names.get(0), names.get(0).endsWith("(5 cartas)"));
        shot(a, "copias");
        tap(names.get(0));
        tap("Somar à coleção");
        shows(UTOPIA, BLUE, MIRROR, ASH, CHIRON);
        assertSees("5 cartas importadas");
    }

    @Test
    public void warnsBeforeSharingAndThenShares() throws Exception {
        load();
        providerOnWindows();
        open(sample());
        menu(R.id.share);
        assertSees("Ainda há dados a conferir");
        shot(a, "aviso_planilha");
        tap("Conferir");
        shows(BLUE, MIRROR, ASH);
        menu(R.id.share);
        tap("Continuar assim");
        Intent chooser = shadowOf(a).getNextStartedActivity();
        assertEquals(Intent.ACTION_CHOOSER, chooser.getAction());
        Intent send = chooser.getParcelableExtra(Intent.EXTRA_INTENT);
        Uri uri = send.getParcelableExtra(Intent.EXTRA_STREAM);
        assertTrue((send.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        assertEquals("content://app.ygoscanner.files/colecao.csv", uri.toString());
        assertEquals(5, CollectionStore.readFile(new File(folder(), "colecao.csv")).size());
    }

    @Test
    public void savesAndImportsTheSheet() throws Exception {
        load();
        open(Collections.singletonList(card(CHIRON, "SGX1-PTC05")));
        Uri target = Uri.parse("content://documentos/colecao.csv");
        ByteArrayOutputStream saved = new ByteArrayOutputStream();
        shadowOf(a.getContentResolver()).registerOutputStream(target, saved);
        until("o preço", () -> sees(money("1,25")));
        menu(R.id.save_as);
        shadowOf(a).receiveResult(shadowOf(a).getNextStartedActivityForResult().intent, Activity.RESULT_OK, new Intent().setData(target));
        settle();
        assertSees("Planilha salva.");
        assertEquals("\uFEFFnome;idioma;edicao;raridade;valor_myp\r\nChiron the Mage;Português;"
                + "SGX1-PTC05 (Speed Duel GX: Duel Academy Box);Common;1,25\r\n", new String(saved.toByteArray(), StandardCharsets.UTF_8));

        // Como o Excel a regravaria: outro separador e outra codificação.
        Uri source = Uri.parse("content://documentos/outra.csv");
        shadowOf(a.getContentResolver()).registerInputStream(source, new ByteArrayInputStream(
                "nome,idioma,edicao,raridade\r\nDark Hole,Francês,BLMR-FR086,Secret Rare\r\n".getBytes("windows-1252")));
        menu(R.id.bring);
        shadowOf(a).receiveResult(shadowOf(a).getNextStartedActivityForResult().intent, Activity.RESULT_OK, new Intent().setData(source));
        settle();
        tap("Somar");
        shows("Dark Hole", CHIRON);
        assertEquals("Francês", row(1).language);
    }
}
