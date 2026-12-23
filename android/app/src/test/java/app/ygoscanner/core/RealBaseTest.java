package app.ygoscanner.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

import app.ygoscanner.core.Catalog.Card;
import app.ygoscanner.core.Catalog.Edition;

/** A base que vai no aplicativo, inteira: todo código, senha e nome precisa levar de volta à carta certa. */
public class RealBaseTest {
    private static Catalog cat;
    private static CodeReader.Index codes;
    private static NameIndex names;

    @BeforeClass
    public static void load() throws IOException {
        cat = Fixture.real();
        codes = new CodeReader.Index(cat);
        names = new NameIndex(cat);
    }

    private static void none(String what, Queue<String> bad) {
        List<String> some = new ArrayList<>(bad);
        assertTrue(some.size() + " " + what + ", como " + some.subList(0, Math.min(8, some.size())), some.isEmpty());
    }

    @Test
    public void hasTheWholeTcg() {
        assertTrue(cat.cards.size() + " cartas", cat.cards.size() >= 14400);
        assertTrue(cat.arts + " artes", cat.arts >= 16800);
        Set<Integer> withArt = new HashSet<>();
        for (int c : cat.artCard) withArt.add(c);
        int without = cat.cards.size() - withArt.size();
        assertTrue(without + " cartas sem arte", without <= 1);
        assertEquals("Common", cat.rarities.get(0));
    }

    @Test
    public void everyCodeIsReadBackInEveryLanguage() {
        Queue<String> bad = new ConcurrentLinkedQueue<>(), weak = new ConcurrentLinkedQueue<>();
        cat.cards.parallelStream().forEach(c -> {
            for (Edition e : c.editions)
                for (String l : e.set.letters) {
                    String code = e.code(l);
                    CodeReader.Reading r = CodeReader.match(code, Collections.singletonList(c));
                    if (r == null || !r.key.equals(e.key()) || r.letters.get(l) > 0.01f) bad.add(code + " (" + c.name + ")");
                    else if (!r.strong) weak.add(code + " (" + c.name + ")");
                }
        });
        none("códigos não voltam para a edição", bad);
        // A mesma carta em YS11-EN024 e YS17-EN024: precisa ser lido duas vezes.
        assertTrue(weak.size() + " códigos parecidos com outro da mesma carta: " + weak, weak.size() <= 40);
    }

    @Test
    public void everyCodeLeadsToItsCard() {
        Queue<String> bad = new ConcurrentLinkedQueue<>();
        cat.cards.parallelStream().forEach(c -> {
            for (Edition e : c.editions) {
                boolean found = false;
                List<CodeReader.Reading> r = codes.lookup(e.code(e.set.letters[0]));
                for (CodeReader.Reading o : r) found |= o.card == c && o.cost <= r.get(0).cost + 0.01f;
                if (!found) bad.add(e.code(e.set.letters[0]) + " (" + c.name + ")");
            }
        });
        none("códigos não levam à carta", bad);
    }

    @Test
    public void everyRarityOfTheEditionIsOffered() {
        EntryRules rules = new EntryRules(cat, codes);
        Queue<String> bad = new ConcurrentLinkedQueue<>();
        cat.cards.parallelStream().forEach(c -> {
            for (Edition e : c.editions) {
                Entry row = rules.withEdition(new Entry(1, c.name, "Português", "", ""), e);
                List<String> offered = Entry.isChoice(row.rarity) ? rules.question(row).options : Entry.options(row.rarity);
                if (!offered.equals(e.rarities)) bad.add(row + " -> " + offered + " em vez de " + e.rarities);
            }
        });
        none("edições não oferecem todas as raridades", bad);
    }

    @Test
    public void everyPasscodeIsReadBack() {
        Queue<String> bad = new ConcurrentLinkedQueue<>();
        for (Card c : cat.cards)
            for (int p : c.passcodes) {
                int read = CodeReader.passcode(String.format("%08d", p));
                if (read != p || cat.byPasscode(p) == null) bad.add(p + " (" + c.name + ")");
            }
        none("senhas não voltam", bad);
    }

    @Test
    public void everyNameIsFoundByTyping() {
        Queue<String> bad = new ConcurrentLinkedQueue<>();
        cat.cards.parallelStream().filter(c -> c.index % 7 == 0).forEach(c -> {
            for (Language l : new Language[]{Language.EN, Language.PT}) {
                boolean found = false;
                for (NameIndex.Hit h : names.search(c.nameIn(l), 12)) found |= h.card == c;
                if (!found) bad.add(c.nameIn(l));
            }
        });
        int old = 0;
        for (Card c : cat.cards)
            for (String n : c.oldNames) {
                old++;
                boolean found = false;
                for (NameIndex.Hit h : names.search(n, 12)) found |= h.card == c;
                if (!found || !cat.byName(n).contains(c)) bad.add(n);
            }
        assertTrue(old + " nomes antigos", old > 150);
        assertEquals("Sky Scout", cat.byName("Harpie's Brother").get(0).name);
        assertEquals("Token", cat.byName("Sheep Token").get(0).name);
        none("nomes não são achados na busca", bad);
    }

    /** Leituras que falharam de verdade nas cartas da pessoa que usa o app. */
    @Test
    public void readsTheCodesThatFailedInRealUse() {
        assertEquals("Wasteland", codes.lookup("SBLS-PT036").get(0).card.name);
        for (String[] p : new String[][]{{"ETCO-P056", "ETCO|056"}, {"SGX3-PI37", "SGX3|I37"}, {"SGX3-IC12", "SGX3|C12"}}) {
            CodeReader.Reading r = codes.lookup(p[0]).get(0);
            assertEquals(p[1], r.key);
            CodeReader.Reading known = CodeReader.match(p[0], Collections.singletonList(r.card));
            assertNotNull(p[0], known);
            assertTrue(p[0], known.strong);
        }
        Card chiron = cat.byName("Chiron the Mage").get(0);
        assertFalse(chiron.editions.isEmpty());
        for (Edition e : chiron.editions) {
            if (!e.set.prefix.startsWith("SGX")) continue;
            assertEquals(e.key(), CodeReader.match(e.code("PT"), Collections.singletonList(chiron)).key);
        }
    }

    /** Artes que a versão 1.3 não tinha, e a ficha genérica, que nem estava na base. */
    @Test
    public void hasTheArtsAddedByTheSweep() {
        int[] arts = new int[cat.cards.size()];
        for (int c : cat.artCard) arts[c]++;
        assertTrue(arts[cat.byName("Token").get(0).index] > 150);
        assertTrue(arts[cat.byName("Dark Magician").get(0).index] >= 8);
        assertEquals(1, cat.byName("Theorealize").size());
    }

    @Test
    public void twentyFiveYearReprintSharesTheCode() {
        List<Edition> both = cat.byName("Dark Magician").get(0).editions("LOB|005");
        assertEquals(2, both.size());
        Edition reprint = both.get(0).set.reprint() ? both.get(0) : both.get(1), first = both.get(reprint == both.get(0) ? 1 : 0);
        assertTrue(reprint.set.reprint());
        assertFalse(first.set.reprint());
        assertTrue("só a reimpressão saiu em português", reprint.in(Language.PT) && !first.in(Language.PT));
    }
}
