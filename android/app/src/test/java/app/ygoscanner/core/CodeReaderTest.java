package app.ygoscanner.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.ygoscanner.core.Catalog.Card;

public class CodeReaderTest {
    private final Catalog cat = Fixture.small();

    private CodeReader.Reading read(String raw, String... names) {
        Card[] cards = new Card[names.length];
        for (int i = 0; i < names.length; i++) cards[i] = cat.byName(names[i]).get(0);
        return CodeReader.match(raw, Arrays.asList(cards));
    }

    private void check(String raw, String card, String key, boolean strong) {
        CodeReader.Reading r = read(raw, card);
        assertNotNull(raw, r);
        assertEquals(raw, key, r.key);
        assertEquals(raw + " custo " + r.cost, strong, r.strong);
    }

    @Test
    public void readsCleanCodes() {
        check("LOB-EN005", "Dark Magician", "LOB|005", true);
        check("LOB-PT005", "Dark Magician", "LOB|005", true);
        check("LOB-005", "Dark Magician", "LOB|005", true);
        check("LOB-E005", "Dark Magician", "LOB|005", true);
        check("sgx1-ptc05", "Chiron the Mage", "SGX1|C05", true);
        check("SBLS-PTS02", "Straight to the Grave", "SBLS|S02", true);
    }

    @Test
    public void toleratesCommonOcrSwaps() {
        check("L0B-ENOO5", "Dark Magician", "LOB|005", false);
        check("LOB-EN0O5", "Dark Magician", "LOB|005", true);
        check("LOB–EN005", "Dark Magician", "LOB|005", true); // travessão
        check("LOB EN005", "Dark Magician", "LOB|005", true); // hífen perdido
        check("SBLS-PTSO2", "Straight to the Grave", "SBLS|S02", true);
    }

    /** Casos reais: o OCR perde uma das letras do idioma. */
    @Test
    public void toleratesMissingLanguageLetter() {
        check("ETCO-P056", "Eternity Knight", "ETCO|056", true);
        check("SGX3-PI37", "Shadow Duelist", "SGX3|I37", true);
        check("SGX3-IC12", "Shadow Duelist", "SGX3|C12", true);
    }

    @Test
    public void oneWrongDigitIsWeak() {
        check("SGX1-PTC06", "Chiron the Mage", "SGX1|C05", false);
        // Entre LOB-005 e LDB-001 da mesma carta: não arrisca.
        assertNull(read("LOB-EN009", "Dark Magician"));
    }

    @Test
    public void refusesTies() {
        // 056 e 058 são da mesma carta: "057" fica no meio.
        assertNull(read("ETCO-PT057", "Eternity Knight"));
    }

    @Test
    public void refusesOtherTexts() {
        assertNull(read("ATK/2500 DEF/2100", "Dark Magician"));
        assertNull(read("SGX3-PT999", "Dark Magician"));
    }

    @Test
    public void prefersTheClosestPrefix() {
        assertEquals("LDB|001", read("LDB-EN001", "Dark Magician").key);
        assertEquals("LOB|005", read("LOB-EN005", "Dark Magician").key);
    }

    @Test
    public void tellsTwinsApart() {
        CodeReader.Reading r = read("SBLS-PT036", "Straight to the Grave", "Wasteland");
        assertEquals("Wasteland", r.card.name);
        assertTrue(r.strong);
    }

    @Test
    public void bestLettersFollowTheReading() {
        assertEquals("LOB-PT005", read("LOB-PT005", "Dark Magician").code());
        assertEquals("LOB-005", read("LOB-005", "Dark Magician").code());
        assertEquals("LOB-E005", read("LOB-E005", "Dark Magician").code());
    }

    @Test
    public void findsTheCardByCodeAlone() {
        CodeReader.Index index = new CodeReader.Index(cat);
        List<CodeReader.Reading> r = index.lookup("SBLS-PT036");
        assertEquals("Wasteland", r.get(0).card.name);
        assertEquals("Straight to the Grave", index.lookup("SBL5-PTSO2").get(0).card.name);
        assertEquals("Eternity Knight", index.lookup("ETCO-P056").get(0).card.name);
        assertTrue(index.lookup("SBLS-PT999").isEmpty());
        assertTrue(index.lookup("Compre 2 cards").isEmpty());
    }

    @Test
    public void readsPasscodes() {
        assertEquals(46986414, CodeReader.passcode("46986414"));
        assertEquals(46986414, CodeReader.passcode("4698G4I4"));
        assertEquals(6986414, CodeReader.passcode("06986414"));
        assertEquals(-1, CodeReader.passcode("4698641"));
        assertEquals(-1, CodeReader.passcode("SOLDADOS"));
    }

    @Test
    public void picksWhatIsWorthTrying() {
        assertTrue(CodeReader.worthTrying("LOB-EN005"));
        assertTrue(CodeReader.worthTrying("SGX3 PTI37"));
        assertFalse(CodeReader.worthTrying("Destrua todos os monstros no campo."));
        assertFalse(CodeReader.worthTrying("ATK"));
    }

    @Test
    public void onlyAModernCodeMayBeMissingFromTheBase() {
        assertEquals("BLZD-PT045", CodeReader.modern("BLZD-PT045"));
        assertEquals("SBC1-ENS11", CodeReader.modern("SBC1-ENS11"));
        // Lidos de verdade no teste com fotos: pedaços e trocas de códigos que estão na base.
        for (String bad : new String[]{"ART-EN07", "TP01-RN037", "IAITT-ES068", "RT-EN131", "IK1JF-N059", "DI13-E330", "2500/2100"})
            assertNull(bad, CodeReader.modern(bad));
    }

    /** LDB é a LOB em português, e o OCR troca O por D: as letras de idioma dizem qual é. */
    @Test
    public void languageLettersSeparateLookAlikePrefixes() {
        List<Catalog.Card> magician = cat.byName("Dark Magician");
        assertEquals("LOB|005", CodeReader.match("LOB-A005", magician).key);
        assertEquals("LDB|001", CodeReader.match("LDB-PT001", magician).key);
    }

    @Test
    public void aBadTextOnlySuggestsTheEdition() {
        List<Catalog.Card> chiron = cat.byName("Chiron the Mage");
        assertNull(CodeReader.match("GK1-PTC05", chiron));
        assertEquals("SGX1|C05", CodeReader.hint("GK1-PTC05", chiron).key);
        assertNull("duas edições igualmente parecidas", CodeReader.hint("TCO-PT05", cat.byName("Eternity Knight")));
        assertNull(CodeReader.hint("2500/2100", chiron));
    }

    @Test
    public void noCandidatesNoReading() {
        assertNull(CodeReader.match("LOB-EN005", Collections.emptyList()));
    }
}
