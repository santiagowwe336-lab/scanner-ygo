package app.ygoscanner.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Um catálogo pequeno, com cartas reais que já deram problema, e o acesso à base verdadeira do app. */
final class Fixture {
    private Fixture() {}

    private static final String MODERN = "EN,PT,SP,FR,DE,IT";
    private static final String[] SETS = {
            "LOB\tLegend of Blue Eyes White Dragon\tEN,-,E,A\t2002-03-08",
            "LOB\tLegend of Blue Eyes White Dragon (25th Anniversary Edition)\t" + MODERN + "\t2023-04-20",
            "SBLS\tSpeed Duel: Arena of Lost Souls\t" + MODERN + "\t2019-03-28",
            "ETCO\tEternity Code\t" + MODERN + "\t2020-05-14",
            "SGX1\tSpeed Duel GX: Duel Academy Box\t" + MODERN + "\t2022-04-07",
            "SGX3\tSpeed Duel GX: Duelists of Shadows\t" + MODERN + "\t2023-09-14",
            "SBC2\tSpeed Duel: Streets of Battle City\t" + MODERN + "\t2024-01-01",
            "LDB\tLegendary Decks B\tEN,PT\t2015-01-01",
    };
    private static final String[] RARITIES = {"Common", "Rare", "Super Rare", "Ultra Rare", "Secret Rare"};
    /** id, nome, moldura, senhas, PT, ES, FR, DE, IT, nomes antigos, edições. */
    private static final String[] CARDS = {
            "46986414\tDark Magician\tnormal\t46986414,36996508\tMago Negro\tMago Oscuro\tMagicien Sombre\tDunkler Magier"
                    + "\tMago Nero\t\t0:005:3;1:005:3.4;6:A01:0.2;7:001:0",
            "43785278\tStraight to the Grave\tspell\t43785278\tDireto para o Túmulo\tDirecto a la Tumba\tDroit au Cimetière"
                    + "\tDirekt ins Grab\tDritto al Cimitero\t\t2:S02:2",
            "23424603\tWasteland\tspell\t23424603\tTerra Devastada\tErial\tDésolation\tÖdland\tTerra Desolata\t\t2:036:0;4:D16:0",
            "16956455\tChiron the Mage\teffect\t16956455\tQuíron, o Mago\tQuirón el Mago\tChiron le Mage\tChiron der Magier"
                    + "\tChirone il Mago\t\t4:C05:0",
            "11111111\tEternity Knight\teffect\t11111111\tCavaleiro Eterno\t\t\t\t\tKnight of Eternity\t3:056:0;3:058:1",
            "22222222\tShadow Duelist\teffect\t22222222\tDuelista das Sombras\tDuelista de las Sombras\t\t\t\t\t5:I37:2;5:C12:0",
            "53129443\tDark Hole\tspell\t53129443\tBuraco Negro\tAgujero Negro\tTrou Noir\tSchwarzes Loch\tVoragine Nera"
                    + "\t\t0:052:2;1:052:2",
            "990000001\tDark Magician (Skill Card)\tskill\t\t\t\t\t\t\t\t6:S01:0",
    };

    private static InputStream lines(String... lines) {
        return new ByteArrayInputStream((String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /** O catálogo pequeno. Os hashes são sorteados (sem relação entre si), dois por carta. */
    static Catalog small() {
        try {
            Random r = new Random(7);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeBytes("YGOH");
            out.writeInt(1);
            out.writeInt(CARDS.length * 2);
            out.writeInt(CardHasher.WORDS * 8);
            for (int i = 0; i < CARDS.length * 2; i++) {
                out.writeInt(i / 2);
                for (int w = 0; w < CardHasher.WORDS; w++) out.writeLong(r.nextLong());
            }
            return Catalog.load(lines(SETS), lines(RARITIES), lines(CARDS), new ByteArrayInputStream(bytes.toByteArray()));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** Pasta dos arquivos que vão no app (os testes rodam em android/app). */
    static File asset(String name) {
        return new File(System.getProperty("assets", "src/main/assets"), name);
    }

    static InputStream open(String name) throws IOException {
        return new FileInputStream(asset(name));
    }

    static Catalog real() throws IOException {
        try (InputStream a = open("sets.tsv"); InputStream b = open("rarities.txt"); InputStream c = open("cards.tsv");
             InputStream d = open("hashes.bin")) {
            return Catalog.load(a, b, c, d);
        }
    }

    static LanguageModel model() {
        try (InputStream in = open("language.tsv")) {
            return new LanguageModel(in);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** "0.72 LOB-EN005" -> uma linha lida nessa altura da carta. */
    static CardText.Line line(String s) {
        int sp = s.indexOf(' ');
        String text = s.substring(sp + 1);
        return new CardText.Line(text, Arrays.asList(text.split(" ")), Float.parseFloat(s.substring(0, sp)));
    }

    static List<CardText.Line> text(String... lines) {
        List<CardText.Line> out = new ArrayList<>();
        for (String s : lines) out.add(line(s));
        return out;
    }

    static File temp() {
        try {
            File f = java.nio.file.Files.createTempDirectory("scanner").toFile();
            f.deleteOnExit();
            return f;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
