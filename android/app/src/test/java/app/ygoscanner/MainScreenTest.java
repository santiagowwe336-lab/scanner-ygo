package app.ygoscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;
import static app.ygoscanner.FakeMyp.money;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;

import app.ygoscanner.core.CollectionStore;
import app.ygoscanner.core.Entry;
import app.ygoscanner.core.ScanEngine;

/** A tela de escanear, sem câmera (o Robolectric não tem uma): perguntas, busca, edição e avisos. */
public class MainScreenTest extends ScreenTest {
    private static final String ASH = "Ash Blossom & Joyous Spring";
    private MainActivity a;

    /** Abre a tela e recusa a câmera. */
    private void open() throws Exception {
        if (library == null) load();
        a = Robolectric.buildActivity(MainActivity.class).setup().get();
        bars(a);
        settle();
        answer(false);
    }

    /** Responde ao pedido de permissão do Android. */
    private void answer(boolean granted) throws Exception {
        ShadowActivity.PermissionsRequest r = shadowOf(a).getLastRequestedPermission();
        ReflectionHelpers.setField(Activity.class, a, "mHasCurrentPermissionsRequest", false); // o Android faria isto
        a.onRequestPermissionsResult(r.requestCode, r.requestedPermissions,
                new int[]{granted ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED});
        settle();
    }

    /** O que o scanner publicaria tendo salvo esta carta por último. */
    private FrameAnalyzer.Snapshot snapshot(ScanEngine.Tone tone, String status, Entry last) {
        FrameAnalyzer.Snapshot s = new FrameAnalyzer.Snapshot();
        s.tone = tone;
        s.status = status;
        s.size = 212;
        s.pending = 3;
        s.last = last;
        s.canUndo = last != null;
        s.question = last == null ? null : library.rules.question(last);
        return s;
    }

    /** Finge que há uma câmera; nas fotos, mostra nela uma carta. */
    private void fakeCamera() throws Exception {
        a.findViewById(R.id.blocked).setVisibility(View.GONE);
        File image = new File(System.getProperty("shots", "?") + "/../ocr/quadro_0.jpg");
        if (!image.exists()) return;
        ImageView v = new ImageView(a);
        v.setImageBitmap(BitmapFactory.decodeFile(image.getPath()));
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ((ViewGroup) a.findViewById(R.id.camera_box)).addView(v, 1);
        settle();
    }

    private void show(FrameAnalyzer.Snapshot s, String name) throws Exception {
        a.show(s);
        settle();
        shot(a, name);
    }

    // ------------------------------------------------------------------ câmera

    @Test
    public void explainsWhyItNeedsTheCamera() throws Exception {
        open();
        assertSees("O scanner precisa da câmera para ver as cartas.");
        assertSees("Sem câmera");
        shot(a, "sem_camera");
        tap("Permitir a câmera");
        pass(3000);
        answer(false);
        assertFalse("recusou no pedido do Android: não insiste", wentToSettings());
        tap("Permitir a câmera");
        answer(false); // recusada de vez, o Android responde na hora, sem perguntar: só resta ir às configurações
        assertTrue(wentToSettings());
    }

    private boolean wentToSettings() {
        for (Intent i; (i = shadowOf(a).getNextStartedActivity()) != null; )
            if (Settings.ACTION_APPLICATION_DETAILS_SETTINGS.equals(i.getAction())) return true;
        return false;
    }

    private int top(int id) {
        int[] at = new int[2];
        a.findViewById(id).getLocationInWindow(at);
        return at[1];
    }

    // ------------------------------------------------------------------ perguntas

    @Test
    public void addsByNameAndAnswersEveryQuestion() throws Exception {
        open();
        assertSees("nenhuma carta");
        tap("Buscar");
        type("florescer cinzas");
        tap(ASH);
        assertRows(ASH + " |  |  | ");
        assertSees("falta a edição e a raridade");
        assertSees("1 carta");
        assertSees("1 a conferir");

        pass(500);
        int editions = library.catalog.byName(ASH).get(0).editions.size();
        tap("Ver todas (" + editions + ")");
        type("ra01");
        shot(a, "edicoes_busca");
        tap("RA01-EN008");
        assertSees("Qual é o idioma?");
        pass(500);
        tap("Português");
        assertRows(ASH + " | Português | RA01-PT008 (25th Anniversary Rarity Collection) | Super Rare / Ultra Rare / Secret Rare"
                + " / Ultimate Rare / Collector's Rare / Quarter Century Secret Rare / Platinum Secret Rare (escolha)");

        assertSees("Qual é a raridade?");
        assertSees("Português, 7 raridades possíveis");
        shot(a, "raridades");
        assertTrue("o painel cobre a explicação de por que não há câmera",
                top(R.id.blocked_text) >= top(R.id.top) + a.findViewById(R.id.top).getHeight()
                        && top(R.id.blocked_action) + a.findViewById(R.id.blocked_action).getHeight() <= top(R.id.panel));
        for (String r : new String[]{"Super Rare", "Ultra Rare", "Secret Rare", "Ultimate Rare", "Collector's Rare",
                "Platinum Secret Rare", "Quarter Century Secret Rare"}) {
            Rect seen = new Rect();
            View chip = find(r);
            assertTrue("falta a opção " + r + "\n" + texts(), chip != null && chip.getGlobalVisibleRect(seen));
            assertTrue(r + " aparece cortada", seen.height() == chip.getHeight() && seen.width() == chip.getWidth());
        }
        pass(500);
        tap("Quarter Century Secret Rare");
        assertRows(ASH + " | Português | RA01-PT008 (25th Anniversary Rarity Collection) | Quarter Century Secret Rare");
        assertFalse(texts(), sees("Qual é a raridade?"));
        assertFalse(texts(), sees("1 a conferir"));
    }

    @Test
    public void ignoresATapMeantForSomethingElse() throws Exception {
        open();
        library.store.add(card(ASH, "RA01-PT008"));
        fakeCamera();
        Entry e = library.store.entries().get(0);
        a.show(snapshot(ScanEngine.Tone.VERDE, "Salva! Coloque a próxima.", e));
        settle();
        tap("Super Rare"); // o botão acabou de aparecer embaixo do dedo
        assertTrue(library.store.get(e.id).pending());
        pass(500);
        tap("Super Rare");
        assertEquals("Super Rare", library.store.get(e.id).rarity);
    }

    @Test
    public void questionCanWaitAndGivesWayToTheNextCard() throws Exception {
        open();
        fakeCamera();
        FrameAnalyzer.Snapshot s = snapshot(ScanEngine.Tone.VERDE, "Salva! Coloque a próxima.", card(ASH, "RA01-PT008"));
        show(s, "main_pergunta");
        tap("Depois");
        assertFalse(sees("Qual é a raridade?"));
        a.show(s);
        assertFalse("a mesma pergunta não volta sozinha", sees("Qual é a raridade?"));

        FrameAnalyzer.Snapshot next = snapshot(ScanEngine.Tone.VERDE, "Salva! Coloque a próxima.", card("Mirror Force", "MRD-EN138"));
        show(next, "main_reimpressao");
        assertSees("Qual é a coleção?");
        FrameAnalyzer.Snapshot hard = snapshot(ScanEngine.Tone.AMBAR, "Lendo o código de Blue-Eyes White Dragon…", next.last);
        hard.question = next.question;
        hard.trouble = "Ainda não li o código, logo abaixo da arte. Deixe-o em foco e sem reflexo.";
        hard.reading = true;
        show(hard, "main_dificuldade");
        assertFalse("com dificuldade na próxima carta, a câmera precisa aparecer inteira", sees("Qual é a coleção?"));
        assertSees("Salvar já");
    }

    @Test
    public void unknownArtOffersTheSearch() throws Exception {
        open();
        fakeCamera();
        FrameAnalyzer.Snapshot s = snapshot(ScanEngine.Tone.VERMELHO, "Não reconheci a carta", card("Blue-Eyes White Dragon").withLanguage("Português"));
        s.trouble = "Não conheço esta arte. Deixe a carta inteira na moldura, com o nome e o código nítidos.";
        s.notes = Collections.singletonList("O código ficou ilegível.");
        s.guesses = library.catalog.byName("Dark Magician");
        show(s, "main_desconhecida");
        assertSees("O código ficou ilegível.");
        tap(a.findViewById(R.id.trouble_action));
        assertSees("Qual é a carta?");
        assertSees("Dark Magician");
        shot(a, "buscar_sugestoes");
    }

    // ------------------------------------------------------------------ valor

    /** Põe a carta na coleção e a mostra como a última salva. */
    private Entry save(Entry e) throws Exception {
        Entry row = library.store.add(e);
        FrameAnalyzer.Snapshot s = snapshot(ScanEngine.Tone.VERDE, "Salva! Coloque a próxima.", row);
        s.photo = android.graphics.Bitmap.createBitmap(300, 438, android.graphics.Bitmap.Config.ARGB_8888);
        s.photo.eraseColor(0xFF7A4B2A);
        s.question = null;
        a.show(s);
        settle();
        return row;
    }

    /** O painel sem perguntas tem sempre a mesma altura: se crescesse a cada carta, a câmera ficaria pulando. */
    private void assertPanelStill() {
        assertEquals(Math.round(a.getResources().getDimension(R.dimen.panel_base) + 24 * a.getResources().getDisplayMetrics().density),
                a.findViewById(R.id.panel).getHeight());
    }

    /** A página que o último toque abriu. */
    private String opened() {
        Intent i = shadowOf(a).getNextStartedActivity();
        return i == null ? null : i.getAction() + " " + i.getDataString();
    }

    @Test
    public void showsWhatTheLastCardIsWorth() throws Exception {
        myp.stock();
        open();
        opened();
        fakeCamera();
        myp.online = false;
        save(card(FakeMyp.CHIRON, "SGX1-PTC05"));
        until("o aviso", () -> sees("Sem internet para buscar o valor."));
        shot(a, "main_sem_internet");
        myp.online = true;
        library.prices.wake();
        String price = money("1,25") + FakeMyp.SOURCE;
        until("o preço", () -> sees(price));
        shot(a, "main_valor");
        assertPanelStill();
        tap(a.findViewById(R.id.price));
        assertEquals("a página da carta", "android.intent.action.VIEW https://mypcards.com/yugioh/produto/" + FakeMyp.id("sgx1-enc05") + "/sgx1-enc05", opened());
        assertEquals("e o valor da coleção", price, ((android.widget.TextView) a.findViewById(R.id.worth)).getText().toString());

        save(card(ASH, "RA01-PT008"));
        until("a faixa", () -> sees(money("11,00") + " a " + money("370,00") + FakeMyp.SOURCE));
        shot(a, "main_valor_faixa");
        assertPanelStill();
        save(library.rules.withLanguage(card(FakeMyp.UTOPIA, "YS11-EN041"), app.ygoscanner.core.Language.PT));
        until("a de outro idioma", () -> sees(money("3,40") + FakeMyp.SOURCE + ", em inglês"));
        shot(a, "main_valor_idioma");
        assertPanelStill();
        myp.sells("Dark Hole", FakeMyp.used("blmr-en086", "Battles of Legend: Monstrous Revenge", "Dark Hole", "2.50", "MP"));
        save(card("Dark Hole", "BLMR-EN086"));
        until("a que ninguém anuncia", () -> sees("Sem anúncio" + FakeMyp.SOURCE));
        assertEquals(money("4,65") + FakeMyp.SOURCE, ((android.widget.TextView) a.findViewById(R.id.worth)).getText().toString());

        save(card(ASH, "MACR-PT036").withRarity("Secret Rare"));
        until("a que não tem média", () -> sees("Menor preço" + FakeMyp.SOURCE + ": " + money("60,00")));
        shot(a, "main_sem_media");
        assertPanelStill();
        save(card(FakeMyp.BLUE)); // falta a edição: não há o que dizer do valor
        assertEquals(View.GONE, a.findViewById(R.id.price).getVisibility());
        library.prices.turn(false);
        until("o total sumir", () -> a.findViewById(R.id.worth).getVisibility() == View.GONE);
    }

    @Test
    public void explainsTheValueInEdit() throws Exception {
        myp.stock();
        myp.sells("Dark Hole", FakeMyp.product("blmr-en086", "Battles of Legend: Monstrous Revenge", "Dark Hole",
                "English/Quarter Century Secret Rare/90.00", "Portuguese/Secret Rare/12.00"));
        myp.average("blmr-en086", "English", "Quarter Century Secret Rare", "NM", "120.00");
        open();
        opened();
        save(card("Dark Hole"));
        tap("Editar");
        assertSees("Escolha a edição para saber o valor.");
        tap("Toque para escolher");
        type("blmr");
        tap("BLMR-EN086");
        until("a faixa", () -> sees(money("12,00") + " a " + money("90,00")));
        tap("Português");
        tap("Quarter Century Secret Rare");
        until("o preço médio", () -> sees(money("120,00")));
        String day = new java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.ROOT).format(new java.util.Date(System.currentTimeMillis()));
        assertSees("Preço médio no MYP Cards em " + day + ", de uma carta em estado NM em inglês. É a mediana: metade dos anúncios custa mais, e metade custa menos. O site não informa a média da versão igual à sua.");
        shot(a, "editar_valor");
        tap("Ver no MYP Cards");
        assertEquals("android.intent.action.VIEW https://mypcards.com/yugioh/produto/" + FakeMyp.id("blmr-en086") + "/blmr-en086", opened());
        tap("Secret Rare");
        assertSees("Sem média");
        assertSees("O MYP Cards não informa o preço médio desta versão. Em " + day + ", à venda: menor " + money("12,00") + ". Ele não entra na soma nem na planilha.");
        shot(a, "editar_sem_media");
        assertEquals("mudar a raridade ou o idioma não pede outra consulta", Collections.singletonList("Dark Hole"), myp.asked);
    }

    // ------------------------------------------------------------------ corrigir a última carta

    @Test
    public void editsDeletesAndUndoesTheLastCard() throws Exception {
        open();
        tap("Buscar");
        type("quimera"); // outra carta, para sobrar uma depois de excluir
        tap(library.names.search("quimera", 1).get(0).card.name);
        tap("Buscar");
        type("harpie's brother"); // o nome impresso nas primeiras
        assertSees("Sky Scout");
        assertSees("Nome antigo: Harpie's Brother");
        shot(a, "buscar_nome_antigo");
        type("dark hole");
        shot(a, "buscar");
        tap("Dark Hole");
        tap("Editar");
        tap("Toque para escolher");
        type("blmr");
        tap("BLMR-EN086");
        tap("Francês");
        assertSees("BLMR-FR086");
        tap("Quarter Century Secret Rare");
        shot(a, "editar");
        assertEquals("nada muda antes de salvar", "", library.store.entries().get(1).edition);
        tap("Salvar");
        assertEquals("Dark Hole | Francês | BLMR-FR086 (Battles of Legend: Monstrous Revenge) | Quarter Century Secret Rare",
                library.store.entries().get(1).toString());

        tap("+1 cópia");
        assertEquals(3, library.store.size());
        tap("Editar");
        tap("Excluir");
        assertEquals(2, library.store.size());
        tap("Desfazer");
        assertEquals("desfazer tira a última que sobrou", 1, library.store.size());
    }

    @Test
    public void sheetOfAnotherSessionClosesItself() throws Exception {
        open();
        Bundle args = Sheet.pack(card("Dark Hole", "BLMR-EN086"));
        args.putLong("session", App.get().session - 1);
        EditSheet old = new EditSheet();
        old.setArguments(args);
        a.getSupportFragmentManager().beginTransaction().add(old, "antigo").commitNow();
        settle();
        assertTrue(a.getSupportFragmentManager().getFragments().isEmpty());
        assertFalse(sees("Salvar"));
    }

    // ------------------------------------------------------------------ avisos ao abrir

    @Test
    public void offersToReviewWhatGainedRarities() throws Exception {
        CollectionStore before = new CollectionStore(folder());
        before.add(new Entry(0, "Dark Magician", "Inglês", "ADC1-EN001 (Advent Calendar)", "Secret Rare"));
        before.add(new Entry(0, "Decode Talker", "Inglês", "YS18-EN043 (Starter Deck: Codebreaker)", "Common"));
        open();
        assertSees("A base ganhou raridades");
        shot(a, "aviso_raridades");
        tap("Marcar para conferir");
        assertEquals("Secret Rare / Prismatic Secret Rare (escolha)", library.store.entries().get(0).rarity);
        assertEquals("Common", library.store.entries().get(1).rarity);
        assertSees("1 a conferir");
        a = Robolectric.buildActivity(MainActivity.class).setup().get();
        settle();
        assertFalse("não pergunta de novo", sees("A base ganhou raridades"));
    }

    @Test
    public void damagedCollectionIsSetAsideNotLost() throws Exception {
        byte[] damaged = "isto não é uma planilha".getBytes(StandardCharsets.UTF_8);
        Files.write(new File(folder(), "colecao.csv").toPath(), damaged);
        open();
        assertEquals(0, library.store.size());
        org.junit.Assert.assertArrayEquals(damaged, Files.readAllBytes(new File(folder(), library.setAside).toPath()));
        assertSees("Não consegui ler a coleção");
        tap("Entendi");
        assertFalse(sees("Não consegui ler a coleção"));
    }

    // ------------------------------------------------------------------ telas pequenas e letras grandes

    /** Nada importante fica fora da tela ou por baixo de outra coisa. */
    private void fits(String name) throws Exception {
        myp.stock();
        open();
        fakeCamera();
        show(snapshot(ScanEngine.Tone.NEUTRO, "Encaixe a carta na moldura", null), name + "_vazia");
        Rect tools = new Rect(), panel = new Rect();
        a.findViewById(R.id.tools).getGlobalVisibleRect(tools);
        a.findViewById(R.id.panel).getGlobalVisibleRect(panel);
        assertTrue("os botões ficam por cima do painel", a.findViewById(R.id.search).getBottom() + tools.top <= panel.top + 1);
        library.store.bring(Collections.nCopies(12, card(FakeMyp.CHIRON, "SGX1-PTC05")), false);
        FrameAnalyzer.Snapshot s = snapshot(ScanEngine.Tone.VERDE, "Salva! Coloque a próxima.", library.store.add(card(ASH, "RA01-PT008")));
        s.trouble = "Não conheço esta arte. Deixe a carta inteira na moldura, com o nome e o código nítidos.";
        a.show(s);
        until("os preços", () -> sees(money("11,00") + " a " + money("370,00") + FakeMyp.SOURCE) && sees(money("15,00") + FakeMyp.SOURCE));
        show(s, name + "_pergunta");
        for (int id : new int[]{R.id.status, R.id.trouble_text, R.id.price, R.id.question, R.id.edit, R.id.again, R.id.undo, R.id.worth, R.id.total}) {
            View v = a.findViewById(id);
            Rect r = new Rect();
            assertTrue("fora da tela: " + a.getResources().getResourceEntryName(id), v.getGlobalVisibleRect(r));
            assertEquals("cortado: " + a.getResources().getResourceEntryName(id), v.getHeight(), r.height());
        }
    }

    @Test
    @Config(qualifiers = "pt-rBR-w320dp-h569dp-xhdpi")
    public void fitsASmallScreen() throws Exception {
        fits("pequena");
    }

    @Test
    public void fitsLargeLetters() throws Exception {
        RuntimeEnvironment.setFontScale(1.5f);
        fits("letra_grande");
    }
}
