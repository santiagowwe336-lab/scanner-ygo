package app.ygoscanner.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.ygoscanner.core.PriceBook.Offer;
import app.ygoscanner.core.PriceBook.Product;
import app.ygoscanner.core.PriceBook.Value;

public class PriceBookTest {
    private static final long NOW = 1_766_500_000_000L, DAY = 24L * 60 * 60 * 1000;
    private static final String MAGICIAN = "Dark Magician", LOB = "Legend of Blue Eyes White Dragon",
            REPRINT = LOB + " (25th Anniversary Edition)", SBC2 = "Speed Duel: Streets of Battle City";

    private final Catalog cat = Fixture.small();
    private final EntryRules rules = new EntryRules(cat, new CodeReader.Index(cat));
    private final File file = new File(Fixture.temp(), "precos.tsv");
    private PriceBook book = open(NOW);

    private PriceBook open(long now) {
        return new PriceBook(file, rules, now);
    }

    private static Entry row(String name, String language, String edition, String rarity) {
        return new Entry(1, name, language, edition, rarity);
    }

    /** offers: "PT Ultra Rare 290.00". */
    private static Product product(String code, String set, String name, String... offers) {
        List<Offer> all = new ArrayList<>();
        for (String o : offers) {
            int end = o.lastIndexOf(' ');
            all.add(new Offer(Language.valueOf(o.substring(0, 2)), o.substring(3, end), Math.round(Double.parseDouble(o.substring(end + 1)) * 100)));
        }
        return new Product("yugioh_" + code, code.contains("-25-") ? "X-25" : "X", set, name, "https://mypcards.com/yugioh/produto/" + code, 0, "", all);
    }

    private static Product used(String code, String set, long least, String condition) {
        return new Product("yugioh_" + code, "X", set, MAGICIAN, "", least, condition, Collections.emptyList());
    }

    private void magician(Product... products) {
        book.put(MAGICIAN, NOW, Arrays.asList(products));
    }

    /** O mesmo produto, com o preço médio de uma versão: "PT Common 3.50". */
    private Product averaged(int id, String version, String condition, Product p) {
        book.put("produto/" + id, NOW, Collections.singletonList(new Product("", "", "", "", "", 0, condition, product("x", "", "", version).offers)));
        return numbered(id, p);
    }

    private static Product numbered(int id, Product p) {
        return new Product(p.code, p.edition, p.set, p.name, "https://mypcards.com/yugioh/produto/" + id + "/x", p.least, p.condition, p.offers);
    }

    @Test
    public void theValueIsTheAverageAndNotTheLowest() {
        Entry pt = row(MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Common"), en = row(MAGICIAN, "Inglês", "SBC2-ENA01 (" + SBC2 + ")", "Common"),
                rare = row(MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Super Rare");
        Product ads = product("sbc2-ena01", SBC2, MAGICIAN, "PT Common 3.50", "PT Super Rare 12.00");
        magician(numbered(7, ads));
        assertEquals("POR_BUSCAR", value(pt));
        PriceBook.Plan p = plan(Collections.singletonList(pt));
        assertNull(p.next);
        assertEquals("produto/7", p.average);
        assertFalse(p.done());
        magician(averaged(7, "PT Common 5.90", "", ads));
        assertEquals("5,90", value(pt));
        assertEquals("5,90", book.cell(pt));
        assertEquals("5,90 em PT", value(en));
        assertTrue(plan(Arrays.asList(pt, en, rare)).done());
        assertEquals("a média é de outra raridade", Value.Kind.MENOR, book.value(rare).kind);
        assertEquals(1200, book.value(rare).cents);
        assertEquals("o menor preço não vai para a planilha", "", book.cell(rare));
        PriceBook.Sum sum = book.sum(Arrays.asList(pt, rare));
        assertEquals("nem para a soma", 590, sum.cents);
        assertEquals(1, sum.lowest);
        averaged(7, "PT Common 2.00", "SP", ads);
        assertEquals("2,00 estado SP", value(pt));
        book = open(NOW);
        assertEquals("fica guardado", "2,00 estado SP", value(pt));
        assertEquals("a raridade em aberto não gasta consulta", true, plan(Collections.singletonList(pt.withRarity(""))).done());
    }

    /** O valor num texto: "8,25", "8,25 em EN", "8,25 raridade Common", "8,25 estado MP", "4,00 a 9,00" ou o que falta. */
    private String value(Entry e) {
        Value v = book.value(e);
        if (v.kind == Value.Kind.FAIXA) return PriceBook.reais(v.cents) + " a " + PriceBook.reais(v.high);
        if (v.kind != Value.Kind.PRECO && v.kind != Value.Kind.MENOR) return v.kind.name();
        return PriceBook.reais(v.cents) + (v.language == null ? "" : " em " + v.language) + (v.rarity.isEmpty() ? "" : " raridade " + v.rarity)
                + (v.condition.isEmpty() ? "" : " estado " + v.condition);
    }

    // ------------------------------------------------------------------ o valor de uma linha

    @Test
    public void usesTheCheapestOfTheSameEditionRarityAndLanguage() {
        magician(product("sbc2-ena01", SBC2, MAGICIAN, "PT Common 3.50", "EN Common 2.00", "PT Super Rare 12.00", "EN Super Rare 1234.5"),
                product("lob-en005", LOB, MAGICIAN, "EN Ultra Rare 320", "PT Ultra Rare 290"),
                product("lob-e005", LOB, MAGICIAN, "EN Ultra Rare 310"));
        assertEquals("3,50", value(row(MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Common")));
        assertEquals("1.234,50", value(row(MAGICIAN, "Inglês", "SBC2-ENA01 (" + SBC2 + ")", "Super Rare")));
        assertEquals("entre dois produtos da edição, o mais barato", "310,00", value(row(MAGICIAN, "Inglês", "LOB-EN005 (" + LOB + ")", "Ultra Rare")));
        Value v = book.value(row(MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Common"));
        assertEquals("https://mypcards.com/yugioh/produto/sbc2-ena01", v.link);
        assertEquals(NOW, v.when);
    }

    @Test
    public void fallsBackToAnotherLanguage() {
        magician(product("sbc2-ena01", SBC2, MAGICIAN, "ES Common 0.10", "PT Common 3.50", "EN Common 2.00", "FR Super Rare 9"));
        String edition = "SBC2-ITA01 (" + SBC2 + ")";
        assertEquals("inglês e português antes dos outros", "2,00 em EN", value(row(MAGICIAN, "Italiano", edition, "Common")));
        assertEquals("9,00 em FR", value(row(MAGICIAN, "Italiano", edition, "Super Rare")));
        assertEquals("idioma ainda não identificado: não há do que ser diferente", "2,00", value(row(MAGICIAN, "", edition, "Common")));
    }

    @Test
    public void prefersThePrincipalVersionOfTheCode() {
        magician(product("sbc2-ena01p1", SBC2, MAGICIAN, "PT Common 1.00", "PT Super Rare 80"), product("sbc2-ena01", SBC2, MAGICIAN, "PT Common 3.50"));
        String edition = "SBC2-PTA01 (" + SBC2 + ")";
        assertEquals("3,50", value(row(MAGICIAN, "Português", edition, "Common")));
        assertEquals("só a variante tem", "80,00", value(row(MAGICIAN, "Português", edition, "Super Rare")));
    }

    @Test
    public void onlyTheOnlyRarityAcceptsAnApproximation() {
        // LDB só saiu em Common; SBC2, em Common e Super Rare.
        magician(product("ldb-en001", "Legendary Decks B", MAGICIAN, "PT Rare 1.00", "EN Rare 0.50"), product("sbc2-ena01", SBC2, MAGICIAN, "PT Common 3.50"));
        assertEquals("1,00 raridade Rare", value(row(MAGICIAN, "Português", "LDB-PT001 (Legendary Decks B)", "Common")));
        assertEquals("a pessoa disse outra raridade", "SEM_ANUNCIO", value(row(MAGICIAN, "Português", "LDB-PT001 (Legendary Decks B)", "Ultra Rare")));
        assertEquals("SEM_ANUNCIO", value(row(MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Super Rare")));
        assertEquals("", book.cell(row(MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Super Rare")));

        magician(used("ldb-en001", "Legendary Decks B", 250, "MP"), used("sbc2-ena01", SBC2, 100, "SP"));
        assertEquals("só há carta usada", "2,50 estado MP", value(row(MAGICIAN, "Português", "LDB-PT001 (Legendary Decks B)", "Common")));
        assertEquals("não dá para saber de qual raridade é", "SEM_ANUNCIO", value(row(MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Common")));
    }

    @Test
    public void openRarityGivesARange() {
        magician(product("sbc2-ena01", SBC2, MAGICIAN, "PT Common 3.50", "PT Super Rare 12.00", "PT Secret Rare 999"));
        String edition = "SBC2-PTA01 (" + SBC2 + ")";
        assertEquals("3,50 a 12,00", value(row(MAGICIAN, "Português", edition, "Common / Super Rare (escolha)")));
        assertEquals("3,50 a 12,00", value(row(MAGICIAN, "Português", edition, "")));
        assertEquals("", book.cell(row(MAGICIAN, "Português", edition, "")));
    }

    @Test
    public void originalAndReprintAreDifferentEditions() {
        magician(product("lob-en005", LOB, MAGICIAN, "EN Ultra Rare 320"), product("lob-25-en005", REPRINT, MAGICIAN, "EN Ultra Rare 8", "EN Secret Rare 35"));
        assertEquals("320,00", value(row(MAGICIAN, "Inglês", "LOB-EN005 (" + LOB + ")", "Ultra Rare")));
        assertEquals("8,00", value(row(MAGICIAN, "Inglês", "LOB-EN005 (" + REPRINT + ")", "Ultra Rare")));
        String either = "LOB-EN005 (" + LOB + ") / LOB-EN005 (" + REPRINT + ") (escolha)";
        assertEquals("8,00 a 320,00", value(row(MAGICIAN, "Inglês", either, "Ultra Rare")));
        assertEquals("a Secret só existe na reimpressão", "8,00 a 320,00", value(row(MAGICIAN, "Inglês", either, "Ultra Rare / Secret Rare (escolha)")));
        assertEquals("sem o nome da coleção, é a original", "320,00", value(row(MAGICIAN, "Inglês", "LOB-EN005", "Ultra Rare")));
    }

    /** As coleções europeias antigas têm outro prefixo, e no MYP estão com a inglesa. */
    @Test
    public void findsRegionalEditionsByTheNameOfTheSet() {
        magician(product("lob-en005", LOB, MAGICIAN, "FR Ultra Rare 60", "EN Ultra Rare 320"));
        assertEquals("60,00", value(row(MAGICIAN, "Francês", "LDD-F003 (" + LOB + ")", "Ultra Rare")));
    }

    @Test
    public void saysWhatIsMissing() {
        assertEquals("INDEFINIDO", value(row(MAGICIAN, "Português", "", "")));
        assertEquals("INDEFINIDO", value(row("A / B (escolha)", "Português", "LDB-PT001", "Common")));
        assertEquals("POR_BUSCAR", value(row(MAGICIAN, "Português", "LDB-PT001 (Legendary Decks B)", "Common")));
    }

    @Test
    public void sameRarityWrittenInOtherWays() {
        for (String[] p : new String[][]{{"Collector's Rare", "Prismatic Style Collector’s Rares"}, {"Collector's Rare", "Prismatic Collector’s Rare"},
                {"Ultimate Rare", "Prismatic Style Ultimate Rare"}, {"Platinum Secret Rare", "Platinum Secret Rares"}, {"Common", "Normal"},
                {"Gold Secret Rare", "Gold Secret"}, {"Shatterfoil Rare", "Shatterfoil"}, {"Ultra Rare (Pharaoh's Rare)", "Ultra Pharaoh’s Rare"},
                {"Ultra Parallel Rare", "Parallel Ultra Rare"}, {"Duel Terminal Normal Parallel Rare", "Duel Terminal Technology Common"},
                {"Duel Terminal Ultra Parallel Rare", "Duel Terminal Technology Ultra Rare"}, {"Rare", "RARE"}})
            assertEquals(p[1], PriceBook.kind(p[0]), PriceBook.kind(p[1]));
        Set<String> all = new HashSet<>();
        String[] different = {"", "Common", "Rare", "Super Rare", "Ultra Rare", "Secret Rare", "Prismatic Secret Rare", "Platinum Secret Rare",
                "Quarter Century Secret Rare", "Ultimate Rare", "Collector's Rare", "Starlight Rare", "Ghost Rare", "Gold Rare", "Premium Gold Rare",
                "Gold Secret Rare", "Ghost/Gold Rare", "Platinum Rare", "Ultra Parallel Rare", "Duel Terminal Ultra Parallel Rare"};
        for (String r : different) assertTrue(r, all.add(PriceBook.kind(r)));
    }

    @Test
    public void readsTheCodesOfTheSite() {
        for (String[] c : new String[][]{{"lob-en005", "LOB|005"}, {"lob-25-en005", "LOB|005"}, {"ra05-en083p1", "RA05|083"}, {"mago-en011aa", "MAGO|011"},
                {"sdy-006", "SDY|006"}, {"sdy-e005", "SDY|005"}, {"rgbt-ensp1", "RGBT|SP1"}, {"ioc-se2", "IOC|SE2"}, {"blar-en10k", "BLAR|10K"},
                {"mvp1-engv3", "MVP1|GV3"}, {"2018-jpp02", "2018|P02"}, {"op07-pt028", "OP07|028"}, {"lckc-en001_v2", "LCKC|001"}, {"sgx1-enp01", "SGX1|P01"},
                {"rp01r-en003", "RP01R|003"}, {"estranho", ""}})
            assertEquals(c[0], c[1], product(c[0], "", "").key);
        assertTrue(product("lob-25-en005", "", "").reprint);
        assertTrue(product("ra05-en083p1", "", "").variant);
        assertFalse(product("sgx1-enp01", "", "").variant);
    }

    // ------------------------------------------------------------------ o que consultar

    private static Entry with(long id, String name, String edition) {
        return new Entry(id, name, "Português", edition, "Common");
    }

    private PriceBook.Plan plan(List<Entry> rows, Long... recent) {
        return book.plan(rows, new HashSet<>(Arrays.asList(recent)), null, NOW - PriceBook.FRESH, Collections.emptySet());
    }

    @Test
    public void asksForTheLastScannedCardFirst() {
        List<Entry> rows = Arrays.asList(with(1, "Wasteland", "SBLS-PT036"), with(2, "Dark Hole", ""), with(3, MAGICIAN, "LDB-PT001"), with(4, "Dark Hole", ""));
        PriceBook.Plan p = plan(rows, 3L);
        assertEquals("a que acabou de entrar", MAGICIAN, p.next);
        assertTrue(p.urgent);
        assertEquals("cada carta uma vez", 3, p.missing);
        magician(averaged(1, "PT Common 1.00", "", product("ldb-en001", "Legendary Decks B", MAGICIAN, "PT Common 0.80")));
        p = plan(rows, 3L);
        assertEquals("depois, da mais nova à mais antiga", "Dark Hole", p.next);
        assertFalse(p.urgent);
        assertEquals("a que está sendo editada passa na frente", "Chiron the Mage",
                book.plan(rows, Collections.emptySet(), with(9, "Chiron the Mage", ""), 0, Collections.emptySet()).next);
        assertEquals(1, p.sum.priced);
        assertEquals(100, p.sum.cents);
        assertEquals(1, p.sum.waiting);
        assertEquals("sem a edição", 2, p.sum.open);
    }

    @Test
    public void asksAgainForOldPricesAfterTheMissingOnes() {
        book.put("Wasteland", NOW - 9 * DAY, Collections.singletonList(product("sbls-en036", "", "Wasteland", "PT Common 1")));
        book.put("Chiron the Mage", NOW - 8 * DAY, Collections.singletonList(product("sgx1-enc05", "", "Chiron the Mage", "PT Common 1")));
        List<Entry> rows = Arrays.asList(with(1, "Wasteland", "SBLS-PT036"), with(2, "Chiron the Mage", "SGX1-PTC05"), with(3, "Dark Hole", ""));
        assertEquals("Dark Hole", plan(rows).next);
        book.put("Dark Hole", NOW, Collections.emptyList());
        PriceBook.Plan p = plan(rows);
        assertEquals("a mais velha", "Wasteland", p.next);
        assertEquals(0, p.missing);
        assertEquals(2, p.old);
        assertEquals("enquanto isso, vale o preço velho", 2, p.sum.lowest);
        assertNull(book.plan(rows, Collections.emptySet(), null, 0, Collections.emptySet()).next);
    }

    @Test
    public void aFailedQuestionGoesToTheEndOfTheLine() {
        book.put("Wasteland", NOW - 9 * DAY, Collections.emptyList());
        List<Entry> rows = Arrays.asList(with(1, "Wasteland", ""), with(2, "Chiron the Mage", ""), with(3, "Dark Hole", ""));
        Set<Long> recent = Collections.singleton(3L);
        Set<String> failed = new HashSet<>(Collections.singletonList("Dark Hole"));
        long since = NOW - PriceBook.FRESH;
        PriceBook.Plan p = book.plan(rows, recent, null, since, failed);
        assertEquals("nem a que acabou de entrar", "Chiron the Mage", p.next);
        assertFalse(p.urgent);
        assertEquals("ela continua faltando", 2, p.missing);
        assertEquals("nem a que está sendo editada", "Chiron the Mage", book.plan(rows, recent, with(9, "Dark Hole", ""), since, failed).next);
        book.put("Chiron the Mage", NOW, Collections.emptyList());
        assertEquals("os preços velhos também vão antes", "Wasteland", book.plan(rows, recent, null, since, failed).next);
        book.put("Wasteland", NOW, Collections.emptyList());
        assertEquals("sobrou só ela: tenta de novo", "Dark Hole", book.plan(rows, recent, null, since, failed).next);
    }

    /** O endereço da consulta pelo nome não aceita barra, e em alguns produtos o MYP escreve o nome de outro jeito. */
    @Test
    public void asksByCodeWhatTheNameDoesNotBring() {
        Entry slash = with(1, "D/D Savant Kepler", "DOCS-PT092 (Dimension of Chaos)");
        assertEquals("yugioh_docs-en092", plan(Collections.singletonList(slash)).next);
        assertNull("sem a edição não há como", plan(Collections.singletonList(slash.withEdition(""))).next);
        book.put("yugioh_docs-en092", NOW, Collections.singletonList(product("docs-en092", "", "D/D Savant Kepler", "PT Common 0.75")));
        assertEquals("0,75", value(slash));

        Entry eternity = with(2, "Eternity Knight", "ETCO-PT056 (Eternity Code)");
        assertEquals("Eternity Knight", plan(Collections.singletonList(eternity)).next);
        book.put("Eternity Knight", NOW, Collections.emptyList());
        assertEquals("POR_BUSCAR", value(eternity));
        assertEquals("yugioh_etco-en056", plan(Collections.singletonList(eternity)).next);
        book.put("yugioh_etco-en056", NOW, Collections.singletonList(product("etco-en056", "", "Knight of Eternity", "PT Common 2.00")));
        assertEquals("o nome antigo da carta", "2,00", value(eternity));
        assertNull(plan(Collections.singletonList(eternity)).next);

        book.put("yugioh_etco-en056", NOW, Collections.singletonList(product("etco-en056", "", "Black Luster Soldier", "PT Common 2.00")));
        assertEquals("esse código no MYP é de outra carta", "SEM_ANUNCIO", value(eternity));
    }

    /** Cartas que a API só acha pelo código, e como ela escreve o nome delas (em 23/12/2026). */
    @Test
    public void acceptsTheSpellingsOfTheSite() {
        for (String[] n : new String[][]{{"\"Infernoble Arms - Almace\"", "Infernoble Arms - Almace"}, {"K9-ØØ \"Hound\"", "K9-ØØ Hound"},
                {"Exstellarknight Constellar Ptolemy Ω7", "Exstellarknight Constellar Ptolemy Omega 7"}, {"Aroma Strategy (Skill Card)", "Aroma Strategy"}}) {
            book.put(n[0], NOW, Collections.emptyList());
            book.put("yugioh_dune-en056", NOW, Collections.singletonList(product("dune-en056", "", n[1], "PT Common 2.00")));
            assertEquals(n[0], "2,00", value(with(1, n[0], "DUNE-PT056 (Duelist Nexus)")));
        }
    }

    @Test
    public void codesFollowTheEdition() {
        magician();
        assertEquals("yugioh_lob-en005", plan(Collections.singletonList(with(1, MAGICIAN, "LOB-EN005 (" + LOB + ")"))).next);
        assertEquals("yugioh_lob-25-en005", plan(Collections.singletonList(with(1, MAGICIAN, "LOB-PT005 (" + REPRINT + ")"))).next);
        assertEquals("yugioh_sbc2-ena01", plan(Collections.singletonList(with(1, MAGICIAN, "SBC2-PTA01 (" + SBC2 + ")"))).next);
    }

    // ------------------------------------------------------------------ arquivo

    @Test
    public void survivesReopening() throws IOException {
        Entry e = row(MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Common");
        magician(used("ldb-en001", "Legendary Decks B", 250, "MP"), product("sbc2-ena01", SBC2, MAGICIAN, "PT Common 3.50", "EN Super Rare 12"));
        book.put("Carta\tcom tabulação", NOW, Collections.emptyList());
        Files.write(file.toPath(), "?\t1766500000000\tDark Hole\n=\tyugioh_x".getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND); // o app foi morto no meio
        book = open(NOW);
        assertEquals("3,50", value(e));
        assertEquals("2,50 estado MP", value(row(MAGICIAN, "Português", "LDB-PT001 (Legendary Decks B)", "Common")));
        assertEquals("a consulta cortada não conta", "Dark Hole", plan(Collections.singletonList(with(1, "Dark Hole", ""))).next);
        Files.write(file.toPath(), "isto\tnão\té\num arquivo de preços\n.\n".getBytes(StandardCharsets.UTF_8));
        book = open(NOW);
        assertEquals("POR_BUSCAR", value(e));
    }

    @Test
    public void forgetsWhatNobodyLooksAtAndShrinks() {
        for (int i = 0; i < 5; i++) magician(product("sbc2-ena01", SBC2, MAGICIAN, "PT Common " + (i + 1)));
        long before = file.length();
        book = open(NOW + 89 * DAY);
        assertEquals("a última resposta", "5,00", value(row(MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Common")));
        assertTrue("o arquivo não encolheu", file.length() < before / 4);
        book = open(NOW + 91 * DAY);
        assertEquals("POR_BUSCAR", value(row(MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Common")));
    }

    @Test
    public void writesReais() {
        for (String[] c : new String[][]{{"0", "0,00"}, {"5", "0,05"}, {"825", "8,25"}, {"99999", "999,99"}, {"100000", "1.000,00"}, {"123456789", "1.234.567,89"}})
            assertEquals(c[1], PriceBook.reais(Long.parseLong(c[0])));
    }

    @Test
    public void sortsByValue() {
        magician(averaged(1, "PT Common 3.50", "", product("sbc2-ena01", SBC2, MAGICIAN, "PT Common 3", "PT Super Rare 12.00")));
        book.put("Dark Hole", NOW, Collections.emptyList());
        List<Entry> rows = Arrays.asList(new Entry(1, MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Common"),
                new Entry(2, "Dark Hole", "Inglês", "LOB-EN052 (" + LOB + ")", "Super Rare"),
                new Entry(3, MAGICIAN, "Português", "SBC2-PTA01 (" + SBC2 + ")", "Super Rare"));
        StringBuilder order = new StringBuilder();
        for (Entry e : EntryQuery.run(rows, rules, book, "", false, EntryQuery.Sort.VALOR)) order.append(e.id);
        assertEquals("sem média vai para o fim", "132", order.toString());
    }
}
