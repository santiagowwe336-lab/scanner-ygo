"""Raridades do TCG: um nome oficial para cada uma, aceitando as variações das fontes.

As fontes escrevem a mesma raridade de vários jeitos ("UR", "ultra rare", "PLatinum Secret Rare",
"Starfoil", "Alternate Rare"...) e o YGOPRODeck às vezes grava outra coluna no lugar ("New", "2",
"Reprint"). canonical() devolve o nome oficial em inglês, ou None se o texto não é uma raridade.

A tabela de apelidos segue a do Yugipedia (Module:Data/static/rarity/data).
"""
from __future__ import annotations

import re

# Nome oficial -> apelidos já normalizados (ver _norm). A ordem é a das opções no app: das mais
# comuns para as mais raras de encontrar.
_TABLE: list[tuple[str, str]] = [
    # "Short Print" e "Super Short Print" são cartas Common com tiragem menor: impressas iguais, quem
    # tem a carta na mão não distingue, e as lojas anunciam como Common.
    ("Common", "c common n normal sp shortprint ssp supershortprint"),
    ("Rare", "r rare"),
    ("Super Rare", "sr super"),
    ("Ultra Rare", "ur ultra"),
    ("Secret Rare", "scr secret se"),
    ("Ultimate Rare", "utr ultimate"),
    ("Collector's Rare", "cr collector"),
    ("Starlight Rare", "str starlight altr alternate"),
    ("Quarter Century Secret Rare", "qcscr quartercenturysecret"),
    ("Platinum Secret Rare", "plscr platinumsecret"),
    ("Prismatic Secret Rare", "pscr prismatic prismaticsecret"),
    ("Ghost Rare", "gr ghost"),
    ("Gold Rare", "gur gold goldultra"),
    ("Gold Secret Rare", "gscr goldsecret"),
    ("Premium Gold Rare", "pgr premiumgold pg"),
    ("Ghost/Gold Rare", "ggr ghostgold"),
    ("Platinum Rare", "plr platinum"),
    ("Starfoil Rare", "sfr starfoil"),
    ("Mosaic Rare", "msr mosaic"),
    ("Shatterfoil Rare", "shr shatterfoil"),
    ("Grand Master Rare", "gmr grandmaster"),
    ("Ultra Rare (Pharaoh's Rare)", "urpr ultrapharaoh ultrararepharaoh ultrararepharaohsrare pharaohsrareultra "
                                    "pharaoh pir"),
    ("Normal Parallel Rare", "npr normalparallel"),
    ("Rare Parallel Rare", "rpr rareparallel"),
    ("Super Parallel Rare", "spr superparallel"),
    ("Ultra Parallel Rare", "upr ultraparallel"),
    ("Secret Parallel Rare", "scpr secretparallel"),
    ("Duel Terminal Normal Parallel Rare", "dnpr duelterminalnormalparallel"),
    ("Duel Terminal Normal Rare Parallel Rare", "dnrpr duelterminalnormalrareparallel"),
    ("Duel Terminal Rare Parallel Rare", "drpr duelterminalrareparallel"),
    ("Duel Terminal Super Parallel Rare", "dspr duelterminalsuperparallel"),
    ("Duel Terminal Ultra Parallel Rare", "dupr duelterminalultraparallel"),
    ("Duel Terminal Secret Parallel Rare", "dscpr duelterminalsecretparallel"),
    ("Extra Secret Rare", "escr extrasecret"),
    ("Ultra Secret Rare", "uscr ultrasecret"),
    ("Secret Ultra Rare", "scur secretultra"),
    ("Holofoil Rare", "hfr holofoil"),
    ("10000 Secret Rare", "10000scr 10000secret"),
]

#: Nomes oficiais, na ordem em que o app os oferece.
ORDER: list[str] = [name for name, _ in _TABLE]
_ALIASES = {alias: name for name, aliases in _TABLE for alias in aliases.split()}
_RANK = {name: i for i, name in enumerate(ORDER)}


def _norm(v: str) -> str:
    """Como o Yugipedia normaliza: minúsculas, sem pontuação, sem o "Rare" e o "s" finais, sem espaços."""
    v = re.sub(r"[/\-_'’()]", "", v.strip().lower())
    v = re.sub(r" rare$", "", v)
    v = re.sub(r"s$", "", v)
    return re.sub(r"\s", "", v)


def canonical(value) -> str | None:
    """Nome oficial da raridade, ou None se o texto não é uma raridade do TCG (vazio, "New", "2"...)."""
    return _ALIASES.get(_norm(str(value))) if value else None


def in_order(names) -> list[str]:
    """Sem repetir, das mais comuns para as mais raras."""
    return sorted(set(names), key=lambda n: _RANK.get(n, len(_RANK)))
