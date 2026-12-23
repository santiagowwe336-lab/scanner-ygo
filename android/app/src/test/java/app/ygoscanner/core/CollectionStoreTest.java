package app.ygoscanner.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class CollectionStoreTest {
    private final File dir = Fixture.temp();
    private LocalDateTime now = LocalDateTime.of(2026, 12, 23, 10, 0);

    private CollectionStore open() throws IOException {
        return new CollectionStore(dir, () -> now);
    }

    private static Entry row(String name) {
        return new Entry(0, name, "Português", "LOB-PT005 (Legend; \"of\" Blue Eyes)", "Common");
    }

    private String file() throws IOException {
        return new String(Files.readAllBytes(new File(dir, "colecao.csv").toPath()), StandardCharsets.UTF_8);
    }

    private static List<Entry> read(byte[] b) throws IOException {
        return CollectionStore.read(new ByteArrayInputStream(b));
    }

    /** O formato que a planilha sempre teve: outras ferramentas leem este arquivo. */
    @Test
    public void fileFormatIsStable() throws IOException {
        CollectionStore s = open();
        s.add(new Entry(0, "Dark Magician", "Português", "LOB-PT005 (Legend of Blue Eyes White Dragon)", "Ultra Rare"));
        assertEquals("\uFEFFnome;idioma;edicao;raridade\r\n"
                + "Dark Magician;Português;LOB-PT005 (Legend of Blue Eyes White Dragon);Ultra Rare\r\n", file());
    }

    @Test
    public void valuesGoInAnExtraColumnThatIsIgnoredWhenRead() throws IOException {
        CollectionStore s = open();
        s.values = e -> e.name.equals("A") ? "1234,50" : "";
        s.add(row("A"));
        s.add(row("B"));
        assertTrue(file(), file().startsWith("\uFEFFnome;idioma;edicao;raridade;valor_myp\r\nA;"));
        assertTrue(file(), file().contains(";Common;1234,50\r\nB;") && file().endsWith(";Common;\r\n"));
        assertEquals(file(), new String(s.sheet(), StandardCharsets.UTF_8));
        assertEquals("[A, B]", names(open()));
        assertTrue(CollectionStore.readFile(s.archive()).get(1).sameData(row("B")));
        s.values = null;
        s.add(row("C"));
        assertFalse(file(), file().contains("valor_myp"));
    }

    @Test
    public void tellsWhenSomethingChangesAndWhichRowsAreNew() throws IOException {
        open().add(row("Antiga"));
        CollectionStore s = open();
        int[] calls = {0};
        s.listener = () -> calls[0]++;
        Entry a = s.add(row("A"));
        assertEquals(Collections.singleton(a.id), s.added());
        s.update(a); // igual
        assertEquals(1, calls[0]);
        s.remove(Collections.singletonList(a.id));
        assertEquals(2, calls[0]);
        assertTrue(s.added().isEmpty());
    }

    @Test
    public void survivesReopening() throws IOException {
        CollectionStore s = open();
        s.add(row("A"));
        s.add(row("B"));
        CollectionStore again = open();
        assertEquals(2, again.size());
        assertTrue(again.entries().get(0).sameData(row("A")));
        assertNull("a sessão começa vazia", again.lastOfSession());
    }

    @Test
    public void updateRemoveAndRestore() throws IOException {
        CollectionStore s = open();
        Entry a = s.add(row("A")), b = s.add(row("B")), c = s.add(row("C"));
        s.update(b.withRarity("Rare"));
        assertEquals("Rare", s.get(b.id).rarity);
        CollectionStore.Removed r = s.remove(Arrays.asList(a.id, b.id));
        assertEquals(2, r.count());
        assertEquals(1, open().size());
        s.restore(r);
        assertEquals("[A, B, C]", names(s));
        assertEquals("[A, B, C]", names(open()));
        assertEquals(c.id, s.lastOfSession().id);
        assertEquals(0, s.remove(Collections.singletonList(999L)).count());
    }

    private static String names(CollectionStore s) {
        StringBuilder b = new StringBuilder();
        for (Entry e : s.entries()) b.append(b.length() == 0 ? "[" : ", ").append(e.name);
        return b.append("]").toString();
    }

    @Test
    public void countsPendingRows() throws IOException {
        CollectionStore s = open();
        Entry a = s.add(row("A").withRarity("Common / Rare (escolha)"));
        s.add(row("B").withLanguage(""));
        s.add(row("C"));
        assertEquals(2, s.pending());
        s.update(a.withRarity("Common"));
        assertEquals(1, s.pending());
    }

    @Test
    public void entriesOnlyChangeWhenSomethingChanges() throws IOException {
        CollectionStore s = open();
        Entry a = s.add(row("A"));
        List<Entry> before = s.entries();
        long revision = s.revision();
        s.update(a); // igual
        assertSame(before, s.entries());
        assertEquals(revision, s.revision());
        s.update(a.withName("B"));
        assertFalse(revision == s.revision());
        assertEquals("a lista antiga não muda", "A", before.get(0).name);
    }

    @Test
    public void keepsADailyCopy() throws IOException {
        CollectionStore s = open();
        for (int i = 0; i < 3; i++) s.add(row("Carta " + i));
        assertEquals("nada antes do primeiro dia", 0, s.copies().size());
        for (int d = 0; d < 20; d++) {
            now = now.plusDays(1);
            s.add(row("Dia " + d));
        }
        assertEquals(15, s.copies().size());
        assertEquals("colecao_2027-01-12.csv", s.copies().get(0).getName());
        assertEquals("como estava no começo do dia", 22, CollectionStore.readFile(s.copies().get(0)).size());
    }

    @Test
    public void archivingStartsEmptyAndKeepsTheOldRows() throws IOException {
        CollectionStore s = open();
        s.add(row("A"));
        File f = s.archive();
        assertEquals(0, s.size());
        assertNull(s.lastOfSession());
        assertEquals("leva_2026-12-23_10-00-00.csv", f.getName());
        assertEquals("A", CollectionStore.readFile(f).get(0).name);
    }

    @Test
    public void bringsRows() throws IOException {
        CollectionStore s = open();
        s.add(row("A"));
        s.bring(Collections.singletonList(row("B")), false);
        assertEquals("[A, B]", names(s));
        s.bring(Collections.singletonList(row("C")), true);
        assertEquals("[C]", names(s));
        assertEquals("a substituída foi guardada", 2, CollectionStore.readFile(s.copies().get(0)).size());
    }

    @Test
    public void readsOlderVersions() throws IOException {
        String v12 = "\uFEFFnome;edicao;codigo_edicao;raridade;valor\r\n"
                + "Dark Magician;Legend of Blue Eyes White Dragon;LOB-EN005;Common / Ultra Rare (confirmar);12,50\r\n";
        Entry e = read(v12.getBytes(StandardCharsets.UTF_8)).get(0);
        assertEquals("Dark Magician |  | LOB-EN005 (Legend of Blue Eyes White Dragon) | Common / Ultra Rare (escolha)", e.toString());
    }

    @Test
    public void readsTheRaritiesOfVersion13() throws IOException {
        for (String[] c : new String[][]{{"Short Print", "Common"}, {"Ghost Rare", "Ghost Rare"}, {"New", ""},
                {"PLatinum Secret Rare / Super Rare (escolha)", "Platinum Secret Rare / Super Rare (escolha)"},
                {"Common / Short Print (escolha)", "Common"}, {"New / Rare / Ultra Rare (escolha)", "Rare / Ultra Rare (escolha)"},
                {"New / Ultra Rare (escolha)", ""}}) // sobrou uma, mas pode haver outras: continua em aberto
            assertEquals(c[0], c[1], read(("nome;idioma;edicao;raridade\r\nX;;;" + c[0] + "\r\n").getBytes(StandardCharsets.UTF_8)).get(0).rarity);
    }

    @Test
    public void readsWhatExcelSaves() throws IOException {
        String csv = "nome;idioma;edicao;raridade\r\nMago;Português;LOB-PT005;Common\r\n;;;\r\n";
        assertEquals("Português", read(csv.getBytes(Charset.forName("windows-1252"))).get(0).language);
        assertEquals(1, read(csv.getBytes(StandardCharsets.UTF_8)).size());
        assertEquals("Common", read(csv.replace(';', ',').getBytes(StandardCharsets.UTF_8)).get(0).rarity);
    }

    @Test(expected = IOException.class)
    public void refusesOtherSpreadsheets() throws IOException {
        read("a;b\r\n1;2\r\n".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void quotesSurvive() throws IOException {
        CollectionStore s = open();
        s.add(row("A;\"B\"\nC"));
        assertEquals(row("A;\"B\"\nC").toString(), open().entries().get(0).toString());
    }
}
