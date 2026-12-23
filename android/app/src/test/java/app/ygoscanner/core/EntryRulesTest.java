package app.ygoscanner.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import app.ygoscanner.core.Catalog.Card;

public class EntryRulesTest {
    private final Catalog cat = Fixture.small();
    private final EntryRules rules = new EntryRules(cat, new CodeReader.Index(cat));

    private Card card(String name) {
        return cat.byName(name).get(0);
    }

    private static Entry row(String name, String language, String edition, String rarity) {
        return new Entry(5, name, language, edition, rarity);
    }

    @Test
    public void choicesRoundTrip() {
        assertEquals("Common / Super Rare (escolha)", Entry.choice(Arrays.asList("Common", "Super Rare")));
        assertEquals(Arrays.asList("Common", "Super Rare"), Entry.options("Common / Super Rare (escolha)"));
        assertEquals("Common", Entry.choice(Collections.singletonList("Common")));
        assertEquals(Collections.emptyList(), Entry.options(""));
        assertEquals("LOB-EN001", row("x", "", "LOB-EN001 (Legend) / LOB-EN001 (Outra) (escolha)", "").code());
    }

    @Test
    public void rowsFromVersion13StillAskForTheRarity() {
        Entry e = row("Dark Magician", "Português", "SBC2-PTA01 (Speed Duel: Streets of Battle City)", "Common / Super Rare (escolha)");
        EntryRules.Question q = rules.question(e);
        assertEquals(Arrays.asList("Common", "Super Rare"), q.options);
        assertEquals("Super Rare", q.answers.get(1).rarity);
        assertEquals(5, q.answers.get(1).id);
    }

    @Test
    public void missingEditionOffersAllOfThem() {
        EntryRules.Question q = rules.question(row("Dark Magician", "Português", "", ""));
        assertEquals(EntryRules.Field.EDICAO, q.field);
        // Só a reimpressão da LOB saiu em português: a original vai para o fim.
        assertEquals(Arrays.asList("LOB-PT005, Reimpressão de 25 anos (2023)", "SBC2-PTA01", "LDB-PT001",
                "LOB-PT005, Original (2002)"), q.options);
        assertEquals("Common", q.answers.get(2).rarity);
    }

    @Test
    public void findsEditionsByWhatIsTyped() {
        Entry e = row("Dark Magician", "Português", "", "");
        assertEquals(4, rules.find(e, "").size());
        assertEquals("SBC2", rules.find(e, "battle city").get(0).set.prefix);
        assertEquals("SBC2", rules.find(e, "sbc2-pta").get(0).set.prefix);
        assertEquals("LDB", rules.find(e, "2015").get(0).set.prefix);
        assertEquals(1, rules.find(e, "secret").size());
        assertTrue(rules.find(e, "sgx1").isEmpty());
        assertTrue(rules.find(row("Carta que não existe", "", "", ""), "").isEmpty());
    }

    @Test
    public void searchesAndSortsTheCollection() {
        java.util.List<Entry> rows = Arrays.asList(
                row("Wasteland", "Português", "SBLS-PT036 (Speed Duel: Arena of Lost Souls)", "Common"),
                row("Chiron the Mage", "Português", "SGX1-PTC05 (Speed Duel GX: Duel Academy Box)", "Common"),
                row("Dark Magician", "Inglês", "", ""));
        assertEquals("Dark Magician", list(rows, "", false, EntryQuery.Sort.RECENTES).get(0).name);
        assertEquals("Chiron the Mage", list(rows, "", false, EntryQuery.Sort.NOME).get(0).name);
        assertEquals("sem código vai para o fim", "Dark Magician", list(rows, "", false, EntryQuery.Sort.EDICAO).get(2).name);
        assertEquals(1, list(rows, "", true, EntryQuery.Sort.ANTIGAS).size());
        assertEquals("pelo nome em português", "Chiron the Mage", list(rows, "quiron", false, EntryQuery.Sort.ANTIGAS).get(0).name);
        assertEquals("pelo código", "Wasteland", list(rows, "sbls-pt036", false, EntryQuery.Sort.ANTIGAS).get(0).name);
        assertEquals(2, list(rows, "portugues common", false, EntryQuery.Sort.ANTIGAS).size());
        assertTrue(list(rows, "exodia", false, EntryQuery.Sort.ANTIGAS).isEmpty());
    }

    private List<Entry> list(List<Entry> rows, String text, boolean pendingOnly, EntryQuery.Sort sort) {
        return EntryQuery.run(rows, rules, null, text, pendingOnly, sort);
    }

    @Test
    public void missingLanguageOffersTheKnownOnesFirst() {
        EntryRules.Question q = rules.question(row("Dark Magician", "", "LDB-EN001 (Legendary Decks B)", "Common"));
        assertEquals("Inglês", q.options.get(0));
        assertEquals("Português", q.options.get(1));
        assertEquals("LDB-PT001 (Legendary Decks B)", q.answers.get(1).edition);
        assertEquals(6, q.options.size());
    }

    @Test
    public void completeRowHasNoQuestion() {
        assertNull(rules.question(row("Chiron the Mage", "Português", "SGX1-PTC05 (Speed Duel GX: Duel Academy Box)", "Common")));
    }

    @Test
    public void changingTheLanguageFixesTheCode() {
        Entry e = row("Chiron the Mage", "Espanhol", "SGX1-ENC05 (Speed Duel GX: Duel Academy Box)", "Common");
        assertEquals("SGX1-PTC05 (Speed Duel GX: Duel Academy Box)", rules.withLanguage(e, Language.PT).edition);
        assertEquals("Common", rules.withLanguage(e, Language.PT).rarity);
        // Português só existe na reimpressão de 25 anos, que tem outras raridades.
        Entry lob = row("Dark Magician", "Inglês", "LOB-EN005 (Legend of Blue Eyes White Dragon)", "Ultra Rare");
        assertEquals("LOB-PT005 (Legend of Blue Eyes White Dragon)", rules.withLanguage(lob, Language.PT).edition);
        // Código fora da base: só troca as letras.
        assertEquals("BLZD-PT045", rules.withLanguage(row("Dark Hole", "", "BLZD-EN045", ""), Language.PT).edition);
    }

    @Test
    public void changingTheCardKeepsOnlyWhatStillFits() {
        Entry e = row("Straight to the Grave", "Português", "SBLS-PT036", "Super Rare");
        Entry w = rules.withCard(e, card("Wasteland"));
        assertEquals("Wasteland | Português | SBLS-PT036 (Speed Duel: Arena of Lost Souls) | Common", w.toString());
        assertEquals("Dark Hole | Português |  | ", rules.withCard(w, card("Dark Hole")).toString());
    }

    @Test
    public void choosingAnEditionUsesTheRowLanguage() {
        Entry e = row("Dark Magician", "Português", "", "");
        assertEquals("SBC2-PTA01 (Speed Duel: Streets of Battle City)",
                rules.withEdition(e, card("Dark Magician").editions("SBC2|A01").get(0)).edition);
    }

    @Test
    public void typedCodeSetsEverything() {
        Entry e = row("Dark Magician", "", "", "");
        Entry got = rules.withCode(e, " sbc2-pta01 ").entry;
        assertEquals("Dark Magician | Português | SBC2-PTA01 (Speed Duel: Streets of Battle City) | Common / Super Rare (escolha)",
                got.toString());
    }

    @Test
    public void typedCodeOfAnotherCardIsPointedOut() {
        EntryRules.Typed t = rules.withCode(row("Straight to the Grave", "Português", "", ""), "SBLS-PT036");
        assertEquals("Wasteland", t.other.name);
        assertEquals("Wasteland | Português | SBLS-PT036 (Speed Duel: Arena of Lost Souls) | Common", t.swapped.toString());
        assertEquals("Straight to the Grave | Português | SBLS-PT036 (Speed Duel: Arena of Lost Souls) | ", t.entry.toString());
    }

    @Test
    public void typedCodeOutsideTheBaseIsKept() {
        EntryRules.Typed t = rules.withCode(row("Dark Hole", "", "", "Common"), "BLZD-PT045");
        assertNull(t.other);
        assertEquals("Dark Hole | Português | BLZD-PT045 | ", t.entry.toString());
        assertNull(rules.withCode(row("Dark Hole", "", "", ""), "abc").entry);
        assertTrue(rules.withCode(row("Dark Hole", "", "", ""), "abc").message.contains("forma de um código"));
    }

    @Test
    public void updatedBaseSuggestsReview() {
        List<Entry> rows = Arrays.asList(
                row("Dark Magician", "Português", "SBC2-PTA01 (Speed Duel: Streets of Battle City)", "Super Rare"),
                row("Chiron the Mage", "Português", "SGX1-PTC05 (Speed Duel GX: Duel Academy Box)", "Common"),
                row("Dark Magician", "Inglês", "SBC2-ENA01 (Speed Duel: Streets of Battle City)", "Common / Super Rare (escolha)"));
        List<Entry> review = rules.toReview(rows, new HashSet<>(Arrays.asList("SBC2|A01", "SGX1|C05")));
        assertEquals(1, review.size());
        assertEquals("Super Rare / Common (escolha)", review.get(0).rarity); // a que já estava vem primeiro
    }

    @Test
    public void oldRowsGetWhatTheBaseKnowsToday() {
        String sbc2 = "SBC2-PTA01 (Speed Duel: Streets of Battle City)";
        List<Entry> now = rules.refreshed(Arrays.asList(
                row("Knight of Eternity", "Inglês", "ETCO-EN058 (Eternity Code)", "Rare"),
                row("Dark Magician", "Português", sbc2, ""),
                row("Chiron the Mage", "Português", "SGX1-PTC05 (Speed Duel GX: Duel Academy Box)", ""),
                row("Dark Magician", "Português", sbc2, "Super Rare / Rare (escolha)"),
                row("Dark Magician", "Português", sbc2, "Ultra Rare"),
                row("Carta que saiu da base", "", "XYZ-EN001", "")));
        assertEquals("Eternity Knight", now.get(0).name);
        assertEquals("Common / Super Rare (escolha)", now.get(1).rarity);
        assertEquals("a única que existe", "Common", now.get(2).rarity);
        assertEquals("Super Rare / Rare / Common (escolha)", now.get(3).rarity);
        assertEquals("o que a pessoa decidiu fica", "Ultra Rare", now.get(4).rarity);
        assertEquals("Carta que saiu da base |  | XYZ-EN001 | ", now.get(5).toString());
        assertEquals(5, now.get(1).id);
    }

    @Test
    public void allRaritiesStartWithTheOnesOfTheEdition() {
        Entry e = row("Dark Magician", "Português", "SBC2-PTA01 (Speed Duel: Streets of Battle City)", "");
        assertEquals(Arrays.asList("Common", "Super Rare", "Rare", "Ultra Rare", "Secret Rare"), rules.allRarities(e));
    }
}
