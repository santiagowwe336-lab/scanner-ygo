"""Testes da montagem da base (sem rede). Rodar na pasta do projeto:

    python -m unittest discover tests
"""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import build_index
import rarities
import yugipedia
from editions import WIKI_CARD, WIKI_LIST, YGOPRODECK, Editions, clean_set_name, split_code


class Rarities(unittest.TestCase):
    def test_names_from_every_source(self):
        for raw, want in {"UR": "Ultra Rare", "ultra rare": "Ultra Rare", "PLatinum Secret Rare": "Platinum Secret Rare",
                          "Starfoil": "Starfoil Rare", "Short Print": "Common", "SSP": "Common",
                          "Collectors Rare": "Collector's Rare", "Ultra Rare (Pharaoh's Rare)": "Ultra Rare (Pharaoh's Rare)",
                          "QCScR": "Quarter Century Secret Rare", "Ghost/Gold Rare": "Ghost/Gold Rare"}.items():
            self.assertEqual(rarities.canonical(raw), want, raw)

    def test_other_columns_are_not_rarities(self):
        for raw in ("New", "2", "Reprint", "", None, "European debut"):
            self.assertIsNone(rarities.canonical(raw), raw)

    def test_order_and_aliases_are_consistent(self):
        self.assertEqual(len(set(rarities.ORDER)), len(rarities.ORDER))
        for name in rarities.ORDER:
            self.assertEqual(rarities.canonical(name), name)
        self.assertEqual(rarities.in_order(["Super Rare", "Common", "Super Rare"]), ["Common", "Super Rare"])


class Codes(unittest.TestCase):
    def test_split(self):
        for code, want in {"LOB-EN001": ("LOB", "EN", "001"), "LOB-001": ("LOB", "", "001"), "LOB-E001": ("LOB", "E", "001"),
                           "SGX3-ENI37": ("SGX3", "EN", "I37"), "SBLS-ENS02": ("SBLS", "EN", "S02"),
                           "DL1-C001": ("DL1", "C", "001"), "mp19-pt123": ("MP19", "PT", "123")}.items():
            self.assertEqual(split_code(code), want, code)

    def test_rejects_other_things(self):
        for code in ("DR1-EN02", "DB-EN51", "LOB-JP001", "LOB", "", None, "LOB-KR001"):
            self.assertIsNone(split_code(code), code)

    def test_set_names(self):
        self.assertEqual(clean_set_name("Structure Deck: Marik (TCG)"), "Structure Deck: Marik")
        self.assertEqual(clean_set_name("Yugi&amp;apos;s  Deck"), "Yugi's Deck")


class Merge(unittest.TestCase):
    def build(self, *prints):
        e = Editions()
        for card, name, code, rs, source in prints:
            e.add(card, name, code, rs, source)
        return e, {k: [(x.code, x.set_name, list(x.rarities)) for x in v] for k, v in e.build().items()}

    def test_union_of_rarities(self):
        _, out = self.build(("1", "Streets of Battle City", "SBC2-ENA01", ["Super Rare"], YGOPRODECK),
                            ("1", "Speed Duel: Streets", "SBC2-ENA01", ["Common", "Super Rare"], WIKI_LIST),
                            ("1", "Speed Duel: Streets", "SBC2-PTA01", ["Super Rare"], WIKI_LIST))
        self.assertEqual(out["1"], [("SBC2-ENA01", "Streets of Battle City", ["Common", "Super Rare"])])

    def test_two_wiki_sources_overrule_a_wrong_extra(self):
        _, out = self.build(("1", "Shadows", "SGX3-ENG01", ["Secret Rare", "Common"], YGOPRODECK),
                            ("1", "Shadows", "SGX3-ENG01", ["Secret Rare"], WIKI_LIST),
                            ("1", "Shadows", "SGX3-ENG01", ["Secret Rare"], WIKI_CARD))
        self.assertEqual(out["1"][0][2], ["Secret Rare"])

    def test_code_claimed_by_two_cards_stays_with_the_confirmed_one(self):
        e, out = self.build(("haDes", "Shadows", "SGX3-ENA11", ["Common"], WIKI_LIST),
                            ("haDes", "Shadows", "SGX3-ENA11", ["Common"], WIKI_CARD),
                            ("fusion", "Shadows", "SGX3-ENA11", ["Common"], YGOPRODECK))
        self.assertEqual(list(out), ["haDes"])
        self.assertEqual(e.rejected, [("SGX3-ENA11", "fusion", "haDes")])

    def test_anniversary_reprint_is_another_edition(self):
        _, out = self.build(("1", "Legend of Blue Eyes White Dragon", "LOB-005", ["Ultra Rare"], YGOPRODECK),
                            ("1", "Legend of Blue Eyes White Dragon (25th Anniversary Edition)", "LOB-PT005",
                             ["Ultra Rare", "Secret Rare"], WIKI_LIST))
        self.assertEqual([x[1:] for x in out["1"]],
                         [("Legend of Blue Eyes White Dragon", ["Ultra Rare"]),
                          ("Legend of Blue Eyes White Dragon (25th Anniversary Edition)", ["Ultra Rare", "Secret Rare"])])


CARD_PAGE = """{{CardTable2
| pt_name = Mago Negro
| es_name = Mago Oscuro<ref>nota</ref>
| alt_name = Black Magician<!-- <br> -->
* Magus of Black<ref name=x>nota</ref>
* {{Ruby|黒|ブラック}}・マジシャン
| image = 1; DarkMagician-RA05-EN-UR-1E.png; DarkMagician-artwork.png
2; DarkMagician-YSD-JP-C.png
| types = Spellcaster / Normal
| password = 46986414
| en_sets =
LOB-EN005; Legend of Blue Eyes White Dragon; Ultra Rare
SBC2-ENA01; [[Speed Duel: Streets of Battle City|Streets]]; Common, Super Rare // comentário
| jp_sets =
DL1-001; Volume 1; Ultra Rare
| lore = O maior dos magos.
}}"""


class Wiki(unittest.TestCase):
    def test_card_page(self):
        c = yugipedia.parse_card(CARD_PAGE)
        self.assertEqual(c["password"], 46986414)
        self.assertEqual(c["names"], {"PT": "Mago Negro", "SP": "Mago Oscuro"})
        self.assertEqual(c["other_names"], ["Black Magician", "Magus of Black"])
        self.assertEqual(c["arts"], ["DarkMagician-RA05-EN-UR-1E.png", "DarkMagician-YSD-JP-C.png"])
        self.assertEqual([f for f in c["arts"] if yugipedia.in_tcg(f)], ["DarkMagician-RA05-EN-UR-1E.png"])
        self.assertEqual(c["sets"][1], {"set_name": "Streets", "set_code": "SBC2-ENA01", "rarities": ["Common", "Super Rare"]})
        self.assertEqual(len(c["sets"]), 2)
        self.assertEqual(yugipedia.frame_type(c), "normal")
        self.assertIsNone(yugipedia.parse_card("#REDIRECT [[Outra]]"))

    def test_set_list(self):
        text = """{{Set list|region=EN|rarities=Common|
SBLS-ENS02; Straight to the Grave; Super Rare // print
SBLS-EN036; Wasteland
SBLS-EN037; Kuriboh; Common, Secret Rare
}}"""
        got = yugipedia.parse_set_list("Set Card Lists:Speed Duel: Arena of Lost Souls (TCG-EN)", text)
        self.assertEqual([(p["set_code"], p["name"], p["rarities"]) for p in got],
                         [("SBLS-ENS02", "Straight to the Grave", ["Super Rare"]), ("SBLS-EN036", "Wasteland", ["Common"]),
                          ("SBLS-EN037", "Kuriboh", ["Common", "Secret Rare"])])
        self.assertEqual(got[0]["set_name"], "Speed Duel: Arena of Lost Souls")

    def test_names_compare_across_sources(self):
        self.assertEqual(yugipedia.norm_name("Évil★Twin Ki-sikil"), yugipedia.norm_name("Evil★Twin Ki-Sikil"))
        self.assertEqual(yugipedia.norm_name("Morphing Jar #2"), yugipedia.norm_name("Morphing Jar 2"))
        self.assertEqual(yugipedia.base_name("Dark Magician (Arkana)"), "Dark Magician")


class OtherNames(unittest.TestCase):
    """Uma linha salva há meses precisa achar a carta, mesmo que ela tenha mudado de nome."""

    @staticmethod
    def card(card_id, name, code=None, frame="effect", other=()):
        c = build_index.new_card(card_id, name, frame, [])
        c["other_names"] = list(other)
        if code:
            prefix, _, number = split_code(code)
            c["editions"] = [{"prefix": prefix, "number": number, "letters": ["EN"], "rarities": ["Common"]}]
        return c

    def test_names_of_the_previous_base(self):
        cards = {"1": self.card(1, "First Striker Advantage", "BLGG-EN048"), "2": self.card(2, "Sky Scout", "LON-EN033",
                 other=["Harpie's Brother", "Sky  Scout", "Token"]), "3": self.card(3, "Token", "LC04-EN004", "token")}
        old = build_index.Previous(Path("não existe"))
        old.cards = {"1": self.card(1, "Early Palm Gets the Win", "BLGG-EN048"), "7": self.card(7, "Sheep Token", "LC04-EN004", "token"),
                     "8": self.card(8, "Ojama Token", None, "token"), "9": self.card(9, "Carta que saiu")}
        build_index.settle_other_names(cards, old)
        self.assertEqual(cards["1"]["other_names"], ["Early Palm Gets the Win"])
        self.assertEqual(cards["2"]["other_names"], ["Harpie's Brother"])  # "Token" hoje é o nome de outra carta
        self.assertEqual(cards["3"]["other_names"], ["Sheep Token", "Ojama Token"])


class Language(unittest.TestCase):
    def test_model_in_use(self):
        path = Path(__file__).resolve().parent.parent / "data" / "language.tsv"
        if not path.exists():
            self.skipTest("rode build_index.py antes")
        import language_model as lm
        table = {}
        for line in path.read_text(encoding="utf-8").splitlines():
            g, *costs = line.split("\t")
            table[g.replace("_", " ")] = [int(c) / 10 for c in costs]
        for lang, text in {"EN": "Destroy all monsters on the field. You can only activate",
                           "PT": "Destrua todos os monstros no campo. Você só pode ativar",
                           "ES": "Destruye todos los monstruos en el Campo. Solo puedes",
                           "FR": "Détruisez tous les monstres sur le Terrain. Vous ne pouvez",
                           "DE": "Zerstöre alle Monster auf dem Spielfeld. Du kannst nur",
                           "IT": "Distruggi tutti i mostri sul Terreno. Puoi attivare solo"}.items():
            self.assertEqual(lm.guess(table, text), lang, text)


if __name__ == "__main__":
    unittest.main()
