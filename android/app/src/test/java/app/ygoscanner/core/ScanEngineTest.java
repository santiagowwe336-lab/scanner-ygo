package app.ygoscanner.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.ygoscanner.core.Catalog.Card;

/** O motor inteiro, com a arte e o texto de cada quadro ditados pelo teste. */
public class ScanEngineTest {
    private static final String PT_TEXT = "0.80 Destrua todos os monstros no campo. Você só pode ativar 1 card por turno.";
    private static final String EN_TEXT = "0.80 Destroy all monsters on the field. You can only activate 1 card per turn.";

    private final Catalog cat = Fixture.small();
    private final CodeReader.Index codes = new CodeReader.Index(cat);
    private final EntryRules rules = new EntryRules(cat, codes);
    private final CardText.Reader reader = new CardText.Reader(cat, codes, new NameIndex(cat), Fixture.model());
    private final List<String> learned = new ArrayList<>();
    private CollectionStore store;
    private ScanEngine engine;
    private double now = 100;
    /** O que está impresso na carta em cena. */
    private List<CardText.Line> printed = Fixture.text();
    private long[] hash = {1, 2, 3, 4, 5, 6, 7, 8};
    private boolean glare, moving;
    private int ocrReads;

    @Before
    public void setUp() throws IOException {
        store = new CollectionStore(Fixture.temp());
        engine = new ScanEngine(cat, store, rules, (c, h) -> learned.add(c.name));
    }

    /** Um quadro em que a arte se parece com estas cartas: nome, diferença, nome, diferença... */
    private void frame(Object... near) {
        List<ArtMatcher.Near> ranking = new ArrayList<>();
        for (int i = 0; i < near.length; i += 2)
            ranking.add(new ArtMatcher.Near(card((String) near[i]), ((Number) near[i + 1]).floatValue()));
        ImageCheck.Look look = new ImageCheck.Look();
        look.present = !ranking.isEmpty() && ranking.get(0).dist < 0.42;
        look.glare = glare;
        look.moving = moving;
        ScanEngine.Frame f = new ScanEngine.Frame(new ArtMatcher.Match(ranking, false, false, 0, null, hash.clone()), look, () -> "foto");
        ScanEngine.Request want = engine.request(f, now);
        CardText t = null;
        if (want != null) {
            ocrReads++;
            List<CardText.Line> visible = new ArrayList<>();
            for (CardText.Line l : printed)
                if (want.codeOnly ? l.y > 0.69f && l.y < 0.785f : want.whole || l.y > 0.55f) visible.add(l);
            t = reader.read(visible, want.cards);
        }
        engine.onFrame(f, t, now);
        engine.tick(now);
        now += 0.3;
    }

    private void frames(int n, Object... near) {
        for (int i = 0; i < n; i++) frame(near);
    }

    /** Ninguém na moldura por alguns segundos. */
    private void empty(double seconds) {
        long[] card = hash;
        hash = new long[]{-1, 0, -1, 0, -1, 0, -1, 0};
        for (double t = 0; t < seconds; t += 0.3) frame("Dark Hole", 0.45);
        hash = card;
    }

    private Card card(String name) {
        return cat.byName(name).get(0);
    }

    private void printed(String... lines) {
        printed = Fixture.text(lines);
    }

    private void saved(String... rows) {
        List<String> got = new ArrayList<>();
        for (Entry e : store.entries()) got.add(e.toString());
        assertEquals(String.join("\n", rows), String.join("\n", got));
    }

    // ------------------------------------------------------------------ o caminho normal

    @Test
    public void savesOnTheFirstFrameWhenArtAndCodeAgree() {
        printed("0.72 LOB-PT005", PT_TEXT);
        frame("Dark Magician", 0.08, "Dark Hole", 0.41);
        saved("Dark Magician | Português | LOB-PT005 (Legend of Blue Eyes White Dragon (25th Anniversary Edition)) | "
                + "Ultra Rare / Secret Rare (escolha)");
        assertEquals(1, ocrReads);
    }

    @Test
    public void savesOnceWhileTheCardStays() {
        printed("0.72 SGX1-PTC05", PT_TEXT);
        frames(20, "Chiron the Mage", 0.1);
        saved("Chiron the Mage | Português | SGX1-PTC05 (Speed Duel GX: Duel Academy Box) | Common");
        assertEquals("Salva! Coloque a próxima.", engine.status(now).text);
        empty(2);
        frames(3, "Chiron the Mage", 0.1);
        assertEquals(2, store.size());
    }

    @Test
    public void waitsForTheCodeThenSavesWithoutIt() {
        printed(PT_TEXT);
        frames(5, "Chiron the Mage", 0.1);
        assertEquals(ScanEngine.State.LENDO, engine.state());
        assertTrue(engine.difficulty(now), engine.difficulty(now).contains("código"));
        frames(12, "Chiron the Mage", 0.1);
        saved("Chiron the Mage | Português |  | ");
        assertEquals(Arrays.asList("O código ficou ilegível."), engine.last().notes);
        assertTrue(store.entries().get(0).pending());
    }

    @Test
    public void codeReadLateIsStillUsed() {
        printed(PT_TEXT);
        frames(4, "Chiron the Mage", 0.1);
        printed("0.72 SGX1-PTC05", PT_TEXT);
        frame("Chiron the Mage", 0.1);
        saved("Chiron the Mage | Português | SGX1-PTC05 (Speed Duel GX: Duel Academy Box) | Common");
    }

    @Test
    public void oneOddFrameDoesNotInterrupt() {
        printed(PT_TEXT);
        frames(3, "Chiron the Mage", 0.1);
        printed();
        frame("Dark Hole", 0.2);
        printed("0.72 SGX1-PTC05", PT_TEXT);
        frame("Chiron the Mage", 0.1);
        saved("Chiron the Mage | Português | SGX1-PTC05 (Speed Duel GX: Duel Academy Box) | Common");
    }

    @Test
    public void swappingCardsSavesBoth() {
        printed(PT_TEXT);
        frames(3, "Chiron the Mage", 0.1);
        printed("0.72 SGX1-PTD16", PT_TEXT);
        frames(3, "Wasteland", 0.1);
        saved("Chiron the Mage | Português |  | ",
                "Wasteland | Português | SGX1-PTD16 (Speed Duel GX: Duel Academy Box) | Common");
    }

    @Test
    public void ignoresFramesWithoutACard() {
        empty(6);
        assertEquals(0, store.size());
        assertEquals("Encaixe a carta na moldura", engine.status(now).text);
        assertEquals("", engine.difficulty(now));
        assertEquals(0, ocrReads);
    }

    // ------------------------------------------------------------------ idioma

    @Test
    public void textSettlesALostLanguageLetter() {
        printed("0.72 ETCO-P056", PT_TEXT);
        frames(2, "Eternity Knight", 0.1);
        saved("Eternity Knight | Português | ETCO-PT056 (Eternity Code) | Common");
    }

    @Test
    public void languageFromCodeWhenThereIsNoText() {
        printed("0.72 SGX3-DEC12");
        frames(2, "Shadow Duelist", 0.1);
        saved("Shadow Duelist | Alemão | SGX3-DEC12 (Speed Duel GX: Duelists of Shadows) | Common");
    }

    @Test
    public void codeWithoutLettersIsEnglish() {
        printed("0.72 LOB-052", EN_TEXT, "0.97 53129443 ©1996 KAZUKI TAKAHASHI");
        frames(2, "Dark Hole", 0.1);
        saved("Dark Hole | Inglês | LOB-052 (Legend of Blue Eyes White Dragon) | Super Rare");
    }

    @Test
    public void codeAndTextInDifferentLanguagesBecomeAQuestion() {
        printed("0.72 SGX1-ENC05", PT_TEXT);
        frames(10, "Chiron the Mage", 0.1);
        assertEquals(1, store.size());
        assertEquals("", store.entries().get(0).language);
        assertEquals(EntryRules.Field.IDIOMA, engine.question().field);
    }

    @Test
    public void misreadLettersLoseToTheText() {
        printed("0.72 SGX1-F4C05", EN_TEXT); // "EN" borrado, mais parecido com "FR"
        frames(3, "Chiron the Mage", 0.1);
        saved("Chiron the Mage | Inglês | SGX1-ENC05 (Speed Duel GX: Duel Academy Box) | Common");
    }

    @Test
    public void aPieceOfTheCodeIsNotANewEdition() {
        printed("0.72 GK1-PTC05", PT_TEXT);
        frames(18, "Chiron the Mage", 0.1);
        saved("Chiron the Mage | Português |  | ");
    }

    @Test
    public void onlyTheCodeLineIsReadOnceTheRestIsKnown() {
        printed("0.06 Quíron, o Mago", PT_TEXT);
        frames(4, "Chiron the Mage", 0.1); // na terceira leitura a carta inteira já deu o nome e o idioma
        ImageCheck.Look look = new ImageCheck.Look();
        ScanEngine.Frame f = new ScanEngine.Frame(new ArtMatcher.Match(
                Arrays.asList(new ArtMatcher.Near(card("Chiron the Mage"), 0.1f)), false, false, 0, null, hash.clone()), look, () -> "foto");
        assertTrue(engine.request(f, now).codeOnly);
        printed("0.72 SGX1-PTC05");
        frame("Chiron the Mage", 0.1);
        saved("Chiron the Mage | Português | SGX1-PTC05 (Speed Duel GX: Duel Academy Box) | Common");
    }

    @Test
    public void readsEvenIfItNeverStopsShaking() {
        printed("0.72 SGX1-PTC05", PT_TEXT);
        moving = true;
        frames(8, "Chiron the Mage", 0.1);
        saved("Chiron the Mage | Português | SGX1-PTC05 (Speed Duel GX: Duel Academy Box) | Common");
    }

    @Test
    public void undecidedLanguageIsSavedForReview() {
        printed("0.72 ETCO-P056");
        frames(10, "Eternity Knight", 0.1);
        assertEquals(1, store.size());
        Entry e = store.entries().get(0);
        assertEquals("", e.language);
        assertTrue(engine.last().notes.get(0), engine.last().notes.get(0).contains("idioma"));
        assertEquals(EntryRules.Field.IDIOMA, engine.question().field);
    }

    // ------------------------------------------------------------------ artes iguais

    @Test
    public void twinsAreSettledByTheCode() {
        printed("0.72 SBLS-PT036", PT_TEXT);
        frame("Straight to the Grave", 0.09, "Wasteland", 0.10);
        saved("Wasteland | Português | SBLS-PT036 (Speed Duel: Arena of Lost Souls) | Common");
    }

    @Test
    public void twinsAreSettledByTheName() {
        printed("0.06 Terra Devastada MAGIA", PT_TEXT);
        frames(18, "Straight to the Grave", 0.09, "Wasteland", 0.10);
        saved("Wasteland | Português |  | ");
    }

    @Test
    public void twinsWithoutTextBecomeAQuestion() {
        printed();
        frames(18, "Straight to the Grave", 0.09, "Wasteland", 0.10);
        assertEquals("Straight to the Grave / Wasteland (escolha)", store.entries().get(0).name);
        EntryRules.Question q = engine.question();
        assertEquals(Arrays.asList("Straight to the Grave", "Wasteland"), q.options);
        assertEquals("Wasteland", q.answers.get(1).name);
        assertNull(engine.last().entry.edition.isEmpty() ? null : "edição");
    }

    // ------------------------------------------------------------------ arte que não está na base

    @Test
    public void unknownArtIsIdentifiedByNameAndCode() {
        printed("0.06 Quíron, o Mago", "0.72 SGX1-PTC05", PT_TEXT);
        frames(5, "Dark Hole", 0.36);
        saved("Chiron the Mage | Português | SGX1-PTC05 (Speed Duel GX: Duel Academy Box) | Common");
        assertEquals(Arrays.asList("Chiron the Mage"), learned);
        frames(10, "Dark Hole", 0.36);
        assertEquals("a mesma carta não entra duas vezes", 1, store.size());
    }

    @Test
    public void unknownArtIsIdentifiedByPasscode() {
        printed("0.97 16956455", PT_TEXT);
        frames(22, "Dark Hole", 0.36);
        saved("Chiron the Mage | Português |  | ");
    }

    @Test
    public void codeAloneIsNotEnoughForUnknownArt() {
        printed("0.72 SGX1-PTC05", PT_TEXT);
        frames(20, "Dark Hole", 0.42, "Wasteland", 0.44);
        assertEquals(0, store.size());
        assertTrue(engine.difficulty(now), engine.difficulty(now).contains("Buscar"));
        assertEquals(0, learned.size());
    }

    @Test
    public void personPicksTheCardAndTheScannerReadsTheRest() {
        printed(PT_TEXT);
        frames(6, "Dark Hole", 0.36);
        engine.pick(card("Chiron the Mage"), now);
        printed("0.72 SGX1-PTC05", PT_TEXT);
        frames(3, "Dark Hole", 0.36);
        saved("Chiron the Mage | Português | SGX1-PTC05 (Speed Duel GX: Duel Academy Box) | Common");
        assertEquals(Arrays.asList("Chiron the Mage"), learned);
    }

    @Test
    public void waitsForThePickedCardToComeBackToTheCamera() {
        engine.pick(card("Chiron the Mage"), now);
        empty(3); // a pessoa ainda está virando o celular para a carta
        assertEquals(0, store.size());
        assertTrue(engine.status(now).text, engine.status(now).text.contains("Chiron the Mage"));
        assertTrue(engine.difficulty(now), engine.difficulty(now).contains("Salve só o nome"));
        printed("0.72 SGX1-PTC05", PT_TEXT);
        frames(3, "Dark Hole", 0.36);
        saved("Chiron the Mage | Português | SGX1-PTC05 (Speed Duel GX: Duel Academy Box) | Common");
    }

    @Test
    public void pickedCardBeatsAWrongArt() {
        printed(PT_TEXT);
        frames(3, "Dark Hole", 0.2);
        engine.pick(card("Chiron the Mage"), now);
        printed("0.72 SGX1-PTC05", PT_TEXT);
        frames(3, "Dark Hole", 0.2);
        saved("Chiron the Mage | Português | SGX1-PTC05 (Speed Duel GX: Duel Academy Box) | Common");
    }

    @Test
    public void pickedCardThatNeverShowsUpIsSavedByName() {
        engine.pick(card("Chiron the Mage"), now);
        empty(21);
        saved("Chiron the Mage |  |  | ");
        assertEquals(EntryRules.Field.EDICAO, engine.question().field);
        engine.pick(card("Dark Hole"), now);
        engine.skip(now);
        assertEquals("Dark Hole", store.entries().get(1).name);
        assertEquals(ScanEngine.State.PRONTO, engine.state());
    }

    // ------------------------------------------------------------------ arte e código discordam

    @Test
    public void nameAndCodeBeatTheArt() {
        printed("0.06 Quíron, o Mago", "0.72 SGX1-PTC05", "0.97 16956455", PT_TEXT);
        frames(8, "Dark Hole", 0.05);
        saved("Chiron the Mage | Português | SGX1-PTC05 (Speed Duel GX: Duel Academy Box) | Common");
    }

    @Test
    public void nameOfAnOldPrintIdentifiesTheCardOfToday() {
        printed("0.06 Knight of Eternity", "0.72 ETCO-EN058", EN_TEXT);
        frames(8, "Dark Hole", 0.36); // arte que não está na base
        saved("Eternity Knight | Inglês | ETCO-EN058 (Eternity Code) | Rare");
    }

    @Test
    public void codeOfAnotherCardIsKeptForReviewWhenTheNameConfirmsTheArt() {
        printed("0.06 Buraco Negro", "0.72 SGX1-PTC05", PT_TEXT);
        frames(18, "Dark Hole", 0.05);
        saved("Dark Hole | Português | SGX1-PTC05 (Speed Duel GX: Duel Academy Box) | ");
        assertTrue(engine.last().notes.get(0), engine.last().notes.get(0).contains("Chiron the Mage"));
    }

    @Test
    public void codeOutsideTheBaseIsKept() {
        printed("0.72 BLZD-PT045", PT_TEXT);
        frames(4, "Dark Hole", 0.05);
        saved("Dark Hole | Português | BLZD-PT045 | ");
        assertTrue(store.entries().get(0).pending());
    }

    // ------------------------------------------------------------------ reimpressão de 25 anos

    @Test
    public void copyrightLineTellsTheReprint() {
        printed("0.72 LOB-EN052", EN_TEXT, "0.97 53129443 ©2020 Studio Dice/SHUEISHA, TV TOKYO, KONAMI");
        frames(2, "Dark Hole", 0.1);
        saved("Dark Hole | Inglês | LOB-EN052 (Legend of Blue Eyes White Dragon (25th Anniversary Edition)) | Super Rare");
    }

    @Test
    public void unknownPrintingBecomesAQuestion() {
        printed("0.72 LOB-EN052", EN_TEXT);
        frames(10, "Dark Hole", 0.1);
        EntryRules.Question q = engine.question();
        assertEquals(EntryRules.Field.EDICAO, q.field);
        assertEquals(Arrays.asList("Original (2002)", "Reimpressão de 25 anos (2023)"), q.options);
        assertEquals("LOB-EN052 (Legend of Blue Eyes White Dragon (25th Anniversary Edition))", q.answers.get(1).edition);
    }

    // ------------------------------------------------------------------ dificuldades

    @Test
    public void explainsGlareAndAsksForMoreMargin() {
        glare = true;
        printed();
        frames(8, "Dark Hole", 0.31, "Wasteland", 0.33);
        assertTrue(engine.difficulty(now), engine.difficulty(now).contains("reflexo"));
    }

    @Test
    public void explainsShaking() {
        moving = true;
        frames(8, "Dark Hole", 0.36);
        assertTrue(engine.difficulty(now), engine.difficulty(now).contains("tremida"));
        assertEquals(0, ocrReads);
    }

    @Test
    public void withoutOcrSavesTheCardAtOnce() {
        engine.ocrOk = false;
        frames(3, "Dark Hole", 0.1);
        saved("Dark Hole |  |  | ");
        assertTrue(engine.last().notes.get(0), engine.last().notes.get(0).contains("não está funcionando"));
    }

    @Test
    public void doesNotKeepWaitingIfTheTextReaderStops() {
        printed(PT_TEXT);
        frames(3, "Dark Hole", 0.1);
        assertEquals(0, store.size());
        engine.ocrOk = false;
        frame("Dark Hole", 0.1);
        assertEquals(1, store.size());
    }

    // ------------------------------------------------------------------ ações

    @Test
    public void undoAndAgain() {
        printed("0.72 SGX1-PTC05", PT_TEXT);
        frames(3, "Chiron the Mage", 0.1);
        engine.again(now);
        assertEquals(2, store.size());
        assertTrue(engine.message(now).contains("2 iguais"));
        engine.undo(now);
        assertEquals(1, store.size());
        assertNotNull(engine.last());
        engine.undo(now);
        assertEquals(0, store.size());
        assertNull(engine.last());
        engine.undo(now); // nada a desfazer
    }

    @Test
    public void removingAnotherCardKeepsTheLastOne() {
        printed("0.72 SGX1-PTC05", PT_TEXT);
        frames(3, "Chiron the Mage", 0.1);
        printed("0.72 SGX3-PTI37", PT_TEXT);
        frames(6, "Shadow Duelist", 0.1);
        engine.remove(store.entries().get(0), now);
        assertEquals(1, store.size());
        assertEquals("Shadow Duelist", engine.last().entry.name);
        assertEquals("foto", engine.last().image);
    }

    @Test
    public void addsByNameWithoutTheCamera() {
        engine.add(card("Chiron the Mage"));
        saved("Chiron the Mage |  |  | ");
        assertEquals(1, engine.saves());
        assertEquals(ScanEngine.State.PRONTO, engine.state());
        assertTrue(engine.last().notes.isEmpty());
    }

    @Test
    public void suggestsCardsForTheSearch() {
        assertTrue(engine.guesses().isEmpty());
        printed("0.06 Quíron, o Mago");
        frames(3, "Dark Hole", 0.32, "Wasteland", 0.45);
        assertEquals("o nome lido vem antes da arte parecida", Arrays.asList(card("Chiron the Mage"), card("Dark Hole")), engine.guesses());
        empty(3);
        assertTrue(engine.guesses().isEmpty());
    }

    @Test
    public void restsWhenNothingHappens() {
        printed("0.72 SGX1-PTC05", PT_TEXT);
        frames(3, "Chiron the Mage", 0.1);
        assertFalse(engine.idle(now, 5));
        frames(20, "Chiron the Mage", 0.1);
        assertTrue("a carta salva continua ali", engine.idle(now, 5));
        empty(3);
        assertTrue(engine.idle(now, 5));
        frame("Dark Hole", 0.36);
        assertFalse("apareceu outra coisa", engine.idle(now, 5));
    }

    @Test
    public void saveNow() {
        printed(PT_TEXT);
        frames(3, "Chiron the Mage", 0.1);
        engine.skip(now);
        assertEquals(1, store.size());
    }

    @Test
    public void rarityQuestionCanBeAnswered() throws IOException {
        printed("0.72 SBC2-PTA01", PT_TEXT);
        frames(2, "Dark Magician", 0.1);
        EntryRules.Question q = engine.question();
        assertEquals(EntryRules.Field.RARIDADE, q.field);
        assertEquals(Arrays.asList("Common", "Super Rare"), q.options);
        store.update(q.answers.get(1));
        assertNull(engine.question());
        saved("Dark Magician | Português | SBC2-PTA01 (Speed Duel: Streets of Battle City) | Super Rare");
        assertFalse(store.entries().get(0).pending());
    }

    @Test
    public void commonestRarityCanBeAssumed() {
        rules.commonest = true;
        printed("0.72 SBC2-PTA01", PT_TEXT);
        frames(2, "Dark Magician", 0.1);
        assertEquals("Common", store.entries().get(0).rarity);
    }

    @Test
    public void pausedDoesNothing() {
        engine.paused = true;
        assertEquals("Pausado", engine.status(now).text);
        assertEquals("", engine.difficulty(now));
    }
}
