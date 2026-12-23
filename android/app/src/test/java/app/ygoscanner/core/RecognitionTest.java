package app.ygoscanner.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import app.ygoscanner.core.Catalog.Card;

/** Nomes, idioma do texto, artes aprendidas e recortes do texto. */
public class RecognitionTest {
    private final Catalog cat = Fixture.small();
    private final NameIndex names = new NameIndex(cat);
    private final LanguageModel model = Fixture.model();

    // ------------------------------------------------------------------ nomes

    @Test
    public void findsNamesInAnyLanguageWithoutAccents() {
        assertEquals("Chiron the Mage", names.search("quiron", 5).get(0).card.name);
        assertEquals(Language.PT, names.search("quiron", 5).get(0).language);
        assertEquals("Dark Hole", names.search("burac neg", 5).get(0).card.name);
        assertEquals("Dark Magician", names.search("dark magician", 5).get(0).card.name);
        assertTrue(names.search("", 5).isEmpty());
        assertTrue(names.search("zzzz", 5).isEmpty());
    }

    @Test
    public void toleratesOcrMistakesInTheName() {
        List<NameIndex.Hit> hits = names.similar("Terra Devastad4", 3, 0.72f);
        assertEquals("Wasteland", hits.get(0).card.name);
        assertEquals(Language.PT, hits.get(0).language);
        assertTrue(names.similar("Compre 2 cards", 3, 0.72f).isEmpty());
    }

    @Test
    public void knowsTheNamePrintedOnOldCards() {
        NameIndex.Hit typed = names.search("knight of et", 5).get(0), read = names.similar("Knight of Etemity", 3, 0.72f).get(0);
        assertEquals("Eternity Knight", typed.card.name);
        assertEquals("Knight of Eternity", typed.oldName);
        assertEquals("Eternity Knight", read.card.name);
        assertEquals(Language.EN, read.language);
        assertEquals("Knight of Eternity", NameIndex.compare("Knight of Eternity", read.card).oldName);
        assertNull("o nome de hoje", names.search("eternity knight", 5).get(0).oldName);
        assertEquals(Collections.singletonList(read.card), cat.byName("knight of eternity"));
    }

    // ------------------------------------------------------------------ idioma

    @Test
    public void tellsTheLanguageOfTheText() {
        String[][] texts = {
                {"PT", "Destrua todos os monstros no campo. Você só pode ativar 1 card por turno."},
                {"EN", "Destroy all monsters on the field. You can only activate 1 card per turn."},
                {"ES", "Destruye todos los monstruos en el Campo. Solo puedes activar 1 carta por turno."},
                {"FR", "Détruisez tous les monstres sur le Terrain. Vous ne pouvez activer qu'une carte par tour."},
                {"DE", "Zerstöre alle Monster auf dem Spielfeld. Du kannst nur 1 Karte pro Spielzug aktivieren."},
                {"IT", "Distruggi tutti i mostri sul Terreno. Puoi attivare solo 1 carta per turno."}};
        for (String[] t : texts)
            assertEquals(t[1], Language.valueOf(t[0]), model.score(Collections.singletonList(t[1])).decided());
        LanguageModel.Score numbers = model.score(Collections.singletonList("2500/2100"));
        assertNull(numbers == null ? null : numbers.decided());
    }

    // ------------------------------------------------------------------ artes aprendidas

    @Test
    public void remembersLearnedArts() throws IOException {
        File file = new File(Fixture.temp(), "artes.tsv");
        Card card = cat.byName("Wasteland").get(0);
        long[] hash = new Random(3).longs(CardHasher.WORDS).toArray();
        LearnedArts learned = new LearnedArts(file, cat, new ArtMatcher(cat));
        learned.learn(card, hash);
        assertEquals(1, learned.size());
        assertEquals("continua depois de fechar o app", 1, new LearnedArts(file, cat, new ArtMatcher(cat)).size());
        learned.clear();
        assertFalse(file.exists());
        assertEquals(0, learned.size());
    }

    @Test
    public void ignoresBrokenLinesOfLearnedArts() throws IOException {
        File file = new File(Fixture.temp(), "artes.tsv");
        String badHash = String.join("", Collections.nCopies(CardHasher.WORDS, "00000000000000zz"));
        java.nio.file.Files.write(file.toPath(), Arrays.asList("23424603\tabc", "23424603\t" + badHash, "x\t" + badHash, "lixo"));
        assertEquals(0, new LearnedArts(file, cat, new ArtMatcher(cat)).size());
    }

    // ------------------------------------------------------------------ recortes

    private static final float[] CARD = {100, 200, 900, 200, 900, 1366, 100, 1366};

    @Test
    public void codeRegionIsRightBelowTheArt() {
        TextRegion r = TextRegion.code(CARD, false, true);
        assertArrayEquals(new float[]{100 + 0.56f * 800, 200 + 0.705f * 1166, 100 + 0.96f * 800, 200 + 0.758f * 1166},
                new float[]{r.quad[0], r.quad[1], r.quad[4], r.quad[5]}, 0.01f);
        assertTrue("ampliado", r.width > 2.9f * 0.40f * 800);
        assertTrue(r.enhanced());
        assertFalse(TextRegion.page(CARD, true).enhanced());
        assertTrue("nas de Pêndulo, à esquerda", TextRegion.code(CARD, true, true).quad[0] < 200);
    }

    @Test
    public void upsideDownCardIsReadUpright() {
        // Os cantos vêm na ordem da carta em pé: com ela de cabeça para baixo, o 1º fica embaixo, à direita.
        float[] flipped = {900, 1366, 100, 1366, 100, 200, 900, 200};
        TextRegion r = TextRegion.page(flipped, false);
        assertTrue("a metade de baixo da carta está em cima no quadro", r.quad[5] < 200 && r.quad[1] < 800);
        assertTrue(r.quad[0] > r.quad[2]);
    }

    @Test
    public void enhancementSpreadsTheContrast() {
        for (boolean tight : new boolean[]{false, true}) {
            TextRegion r = TextRegion.code(CARD, false, tight);
            int[] px = new int[r.width * r.height];
            for (int i = 0; i < px.length; i++) {
                int y = i / r.width, x = i % r.width;
                boolean letter = y > r.height / 3 && y < r.height / 2 && x % 40 < 8;
                px[i] = 0xff000000 | (letter ? 60 : 80) * 0x10101; // quase sem contraste
            }
            r.enhance(px);
            int lo = 255, hi = 0;
            for (int p : px) {
                lo = Math.min(lo, p & 255);
                hi = Math.max(hi, p & 255);
            }
            assertTrue("de 20 níveis para " + (hi - lo), hi - lo >= 60);
        }
    }

    @Test
    public void mapsTheUprightFrameToTheSensor() {
        int[] crop = {0, 0, 1920, 1080}; // o sensor fica deitado
        float[] at = {10, 20, 10, 20, 10, 20, 10, 20};
        float[][] expected = {{10, 20}, {20, 1070}, {1910, 1060}, {1900, 10}};
        for (int i = 0; i < 4; i++)
            assertArrayEquals(expected[i], Arrays.copyOf(CardLocator.toSensor(at, crop, 90 * i), 2), 0.01f);
    }
}
