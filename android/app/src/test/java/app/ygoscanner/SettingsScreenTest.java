package app.ygoscanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;

import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.shadows.ShadowToast;

import app.ygoscanner.core.Entry;

public class SettingsScreenTest extends ScreenTest {
    private SettingsActivity a;

    private void open() throws Exception {
        if (library == null) load();
        a = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        bars(a);
        settle();
    }

    @Test
    public void remembersTheChoices() throws Exception {
        App.get().prefs().edit().putBoolean(App.SOUND, false).apply(); // na 1.3, uma opção só para som e vibração
        open();
        SharedPreferences prefs = App.get().prefs();
        assertFalse(((android.widget.CompoundButton) find("Vibrar ao salvar")).isChecked());
        tap("Som ao salvar");
        assertTrue(prefs.getBoolean(App.SOUND, false));
        assertFalse("ligar o som não liga a vibração", Feedback.vibrates(prefs));
        tap("Vibrar ao salvar");
        assertTrue(Feedback.vibrates(prefs));
        shot(a, "ajustes");
    }

    @Test
    public void turnsTheValuesOff() throws Exception {
        open();
        assertTrue(library.prices.on());
        tap("Buscar no MYP Cards");
        assertFalse(library.prices.on());
        assertFalse(sees("Usar uma chave"));
        assertFalse("vale na próxima vez que o app abrir", App.get().prefs().getBoolean(App.PRICES, true));
        tap("Buscar no MYP Cards");
        assertTrue(library.prices.on());
        tap("Pedir chave");
        assertEquals("https://mypcards.com/acesso-api", shadowOf(a).getNextStartedActivity().getDataString());
    }

    @Test
    public void takesAnAccessKeyAndNeverShowsIt() throws Exception {
        open();
        assertSees("Sem chave de acesso, a busca faz 10 consultas por minuto. Com uma, são 60. Ela é gratuita: peça no site, com a sua conta do MYP Cards.");
        tap("Usar uma chave");
        type("chave com espaço");
        shot(a, "ajustes_chave");
        tap("Salvar");
        assertSees("A chave não tem espaços nem acentos. Copie-a de novo.");
        type("  errada-123\n"); // sobras de quem copia e cola
        tap("Salvar");
        assertSees("A chave está guardada neste celular e vale a partir da próxima busca.");
        assertEquals("errada-123", App.get().mypKey());
        library.store.add(card("Dark Hole", "BLMR-EN086"));
        until("a recusa", () -> sees("O MYP Cards não reconheceu a chave. Confira se ela foi copiada inteira."));
        assertEquals("errada-123", myp.key);

        tap("Trocar chave");
        assertFalse("a chave guardada não aparece", texts().contains("errada-123"));
        type(FakeMyp.KEY);
        tap("Salvar");
        myp.limit = 60;
        library.store.add(card(FakeMyp.CHIRON, "SGX1-PTC05"));
        until("a chave boa", () -> sees("Chave aceita: a busca faz 60 consultas por minuto."));
        shot(a, "ajustes_chave_aceita");
        assertFalse(texts(), texts().contains(FakeMyp.KEY));
        assertFalse("não vai junto com as outras preferências", App.get().prefs().getAll().containsValue(FakeMyp.KEY));

        tap("Trocar chave");
        tap("Remover");
        assertEquals("", App.get().mypKey());
        assertSees("Usar uma chave");
    }

    @Test
    public void commonestRarityIsUsedWithoutAsking() throws Exception {
        open();
        String ash = "Ash Blossom & Joyous Spring";
        assertTrue(Entry.isChoice(card(ash, "RA01-PT008").rarity));
        tap("Usar a mais comum");
        assertEquals("Super Rare", card(ash, "RA01-PT008").rarity);
        assertTrue("vale na próxima vez que o app abrir", App.get().prefs().getBoolean(App.COMMONEST, false));
        tap("Perguntar qual é");
        assertTrue(Entry.isChoice(card(ash, "RA01-PT008").rarity));
    }

    @Test
    public void forgetsLearnedArtsOnlyIfConfirmed() throws Exception {
        load();
        library.learned.learn(library.catalog.byName("Dark Hole").get(0), new long[]{1, 2, 3, 4, 5, 6, 7, 8});
        open();
        assertSees("O scanner aprendeu 1 arte que não está na base, com uma carta que você mostrou.");
        tap("Esquecer as artes");
        tap("Cancelar");
        assertEquals(1, library.learned.size());
        tap("Esquecer as artes");
        tap("Esquecer");
        assertEquals(0, library.learned.size());
        assertEquals(View.GONE, a.findViewById(R.id.forget).getVisibility());
    }

    @Test
    public void sharesTheReadingReport() throws Exception {
        open();
        tap("Compartilhar relatório");
        assertEquals("Escaneie algumas cartas antes: o relatório está vazio.", ShadowToast.getTextOfLatestToast());
        library.analyzer.act((engine, now) -> engine.log("SALVA Dark Hole"));
        tap("Compartilhar relatório");
        Intent send = shadowOf(a).getNextStartedActivity().getParcelableExtra(Intent.EXTRA_INTENT);
        String text = send.getStringExtra(Intent.EXTRA_TEXT);
        assertTrue(text, text.startsWith("Scanner YGO 1.6, base de ") && text.endsWith("SALVA Dark Hole"));
    }
}
