"""Junta as impressões das cartas vindas das várias fontes numa lista só, sem perder raridades.

Uma edição é uma carta com um código: prefixo + número ("LOB" + "001"), seja qual for o idioma:
LOB-EN001, LOB-E001 e LOB-001 são a mesma edição, com letras de idioma diferentes. As fontes às vezes
dão nomes diferentes ao mesmo produto ("Magic Ruler" / "Spell Ruler", "Premium Pack (TCG)"): quem
identifica a edição é o código, e o nome é só um rótulo.

A exceção são as reimpressões de 25 anos ("Legend of Blue Eyes White Dragon (25th Anniversary
Edition)"), que repetem os códigos das coleções originais: são outro produto, com outras raridades e
outros idiomas (LOB-PT001 só existe nelas), então viram uma edição à parte.
"""
from __future__ import annotations

import html
import re
from collections import Counter, defaultdict
from dataclasses import dataclass, field

import rarities

#: Código de carta: prefixo, letras de idioma, número (3 últimos caracteres).
CODE = re.compile(r"([A-Z0-9]{2,5})-([A-Z]{0,2})([A-Z0-9]{3})")
#: Letras de idioma aceitas no código (C = francês do Canadá, A = inglês da Oceania, AE = inglês da Ásia).
LETTERS = ("EN", "PT", "SP", "FR", "DE", "IT", "", "E", "P", "S", "F", "G", "I", "C", "A", "AE")

#: Fontes, da preferida para dar nome ao produto à menos preferida.
YGOPRODECK, WIKI_LIST, WIKI_CARD = "YGOPRODeck", "Yugipedia (lista)", "Yugipedia (carta)"
_SOURCES = (YGOPRODECK, WIKI_LIST, WIKI_CARD)


def split_code(code: str) -> tuple[str, str, str] | None:
    """"LOB-EN001" -> ("LOB", "EN", "001"); None se não é um código de carta do TCG. Os cartões de dica
    das coleções antigas têm número de 2 dígitos ("DR1-EN02", "DB-EN51") e não são cartas de jogo."""
    m = CODE.fullmatch((code or "").strip().upper())
    if not m or m.group(2) not in LETTERS:
        return None
    rest = m.group(2) + m.group(3)
    if len(rest) == 4 and rest[:2] in LETTERS and rest[2:].isdigit():
        return None
    return m.groups()


def clean_set_name(name: str) -> str:
    """"Structure Deck: Marik (TCG)" -> "Structure Deck: Marik"; desfaz entidades HTML ("&apos;")."""
    name = html.unescape(html.unescape(name or ""))
    return re.sub(r"\s*\(TCG\)$", "", re.sub(r"\s+", " ", name).strip())


def is_reprint(set_name: str) -> bool:
    """Reimpressão de aniversário, que repete os códigos de uma coleção antiga."""
    return bool(re.search(r"25th anniversary edition", set_name, re.I))


@dataclass(frozen=True)
class Edition:
    """Edição pronta de uma carta."""
    prefix: str
    number: str
    set_name: str
    rarities: tuple[str, ...]
    letters: tuple[str, ...]
    #: Raridades que só o YGOPRODeck dava e as duas fontes do Yugipedia desmentem.
    dropped: tuple[str, ...] = ()

    @property
    def code(self) -> str:
        """Código com as letras preferidas: inglês atual, senão as primeiras que existem."""
        return f"{self.prefix}-{self.letters[0] if self.letters else ''}{self.number}"


@dataclass
class _Item:
    rarities: dict[str, set] = field(default_factory=lambda: defaultdict(set))
    names: dict[str, int] = field(default_factory=dict)
    letters: dict[str, set] = field(default_factory=lambda: defaultdict(set))  # letras -> fontes


class Editions:
    """Acumula impressões (add) e devolve as edições de cada carta (build)."""

    def __init__(self) -> None:
        self._items: dict[tuple, _Item] = defaultdict(_Item)
        self._size: dict[tuple[str, str], set] = defaultdict(set)  # (prefixo, nome) -> cartas
        #: Textos que vieram na coluna de raridade e não são raridade ("New", "2"...).
        self.junk: Counter = Counter()
        #: Códigos que alguma fonte deu à carta errada: (código, carta recusada, carta certa).
        self.rejected: list[tuple[str, str, str]] = []

    def add(self, card: str, set_name: str, set_code: str, raw_rarities, source: str) -> bool:
        """Uma impressão. Devolve False se o código não é de carta do TCG."""
        parts, name = split_code(set_code), clean_set_name(set_name)
        if parts is None or not name:
            return False
        prefix, letters, number = parts
        item = self._items[(card, prefix, number, is_reprint(name))]
        item.letters[letters].add(source)
        item.names[name] = min(item.names.get(name, 99), _SOURCES.index(source))
        self._size[(prefix, name)].add((card, number))
        for raw in raw_rarities:
            r = rarities.canonical(raw)
            if r:
                item.rarities[source].add(r)
            elif raw:
                self.junk[str(raw)] += 1
        return True

    def _settle_conflicts(self) -> None:
        """Código dado a mais de uma carta (ex.: SGX3-ENA11, que é Dark Ruler Ha Des e o YGOPRODeck também
        dá a Dark Fusion): fica com a carta que mais fontes confirmam."""
        claims: dict[tuple, dict[str, int]] = defaultdict(dict)
        for (card, prefix, number, reprint), item in self._items.items():
            for letters, sources in item.letters.items():
                claims[(prefix, letters, number, reprint)][card] = len(sources)
        for (prefix, letters, number, reprint), by_card in claims.items():
            winner = max(by_card, key=by_card.get)
            for card, n in by_card.items():
                if n < by_card[winner]:
                    key = (card, prefix, number, reprint)
                    del self._items[key].letters[letters]
                    self.rejected.append((f"{prefix}-{letters}{number}", card, winner))
                    if not self._items[key].letters:
                        del self._items[key]

    def _label(self, prefix: str, item: _Item) -> str:
        """O nome da fonte preferida; entre vários, o do produto com mais cartas."""
        return min(item.names, key=lambda n: (item.names[n], -len(self._size[(prefix, n)]), len(n), n))

    @staticmethod
    def _rarities(item: _Item) -> tuple[set, set]:
        """(raridades, descartadas). Quando a lista da edição e a página da carta no Yugipedia (feitas à
        mão, separadamente) concordam, valem elas: conferido nas galerias de imagens, o que o YGOPRODeck
        lista a mais nesses casos é erro. Sem as duas, vale a união de tudo: é melhor oferecer uma
        opção a mais do que gravar a raridade errada sem perguntar."""
        a, b, c = (item.rarities.get(s, set()) for s in (WIKI_LIST, WIKI_CARD, YGOPRODECK))
        if a and a == b:
            return set(a), c - a
        return a | b | c, set()

    def build(self) -> dict[str, list[Edition]]:
        """carta -> edições, por código (a reimpressão de aniversário depois da original)."""
        self._settle_conflicts()
        out: dict[str, list[Edition]] = defaultdict(list)
        for (card, prefix, number, reprint), item in sorted(self._items.items(), key=lambda kv: kv[0]):
            keep, dropped = self._rarities(item)
            out[card].append(Edition(prefix, number, self._label(prefix, item), tuple(rarities.in_order(keep)),
                                     tuple(l for l in LETTERS if l in item.letters),
                                     tuple(rarities.in_order(dropped))))
        return dict(out)
