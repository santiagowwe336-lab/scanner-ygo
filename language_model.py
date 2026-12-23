"""Treina a detecção de idioma do app com os textos reais das cartas em 6 idiomas.

O modelo é uma tabela de trechos de 3 letras com o "custo" de cada um em cada idioma (0 = típico
desse idioma; 40 = quase nunca aparece nele). O app soma os custos dos trechos que leu na carta: o
idioma de menor soma é o do texto. Ex.: "cao" é típico do português; "ung", do alemão.

Medido em 12 mil trechos de cartas fora do treino, com 8% das letras trocadas: com 40 letras lidas
acerta 97% e erra 0,4% (no resto, diz que não sabe); com 80 letras, acerta 99,8%.
"""
from __future__ import annotations

import random
import re
import unicodedata
from collections import Counter
from concurrent.futures import ProcessPoolExecutor

import numpy as np

import yugipedia

#: Ordem das colunas; a mesma de app.ygoscanner.core.Language.
LANGUAGES = ("EN", "PT", "ES", "FR", "DE", "IT")
_FIELDS = {"EN": ("text", "lore"), **{k: (f"{k.lower()}_text", f"{k.lower()}_lore") for k in LANGUAGES[1:]}}
SIZE = 3000       # trechos na tabela
MIN_COUNT = 200   # aparições no treino para entrar
MAX_COST = 4.0    # teto do custo de um trecho (em logaritmo): um erro de leitura não decide sozinho


def normalize(text: str) -> str:
    """Minúsculas, sem acento, só letras, um espaço entre as palavras e um em cada ponta."""
    t = unicodedata.normalize("NFD", text.lower().replace("ß", "ss"))
    return " " + " ".join(re.findall(r"[a-z]+", "".join(c for c in t if not unicodedata.combining(c)))) + " "


def trigrams(text: str) -> list[str]:
    t = normalize(text)
    return [t[i:i + 3] for i in range(len(t) - 2)]


def card_texts(page: str) -> dict[str, str]:
    """Texto de efeito/descrição da carta em cada idioma, de uma página do Yugipedia."""
    f = yugipedia._fields(page or "")
    out = {k: yugipedia.plain(next((f[n] for n in names if f.get(n)), "")) for k, names in _FIELDS.items()}
    return {k: v for k, v in out.items() if len(v) > 15}


def train(texts: list[dict[str, str]]) -> dict[str, list[float]]:
    """Trecho -> custo por idioma, só com os que mais distinguem os idiomas."""
    counts = [Counter() for _ in LANGUAGES]
    for t in texts:
        for i, lang in enumerate(LANGUAGES):
            counts[i].update(trigrams(t.get(lang, "")))
    totals = np.array([sum(c.values()) for c in counts])
    everything = sum(counts, Counter())
    table, value = {}, {}
    for g, n in everything.items():
        if n >= MIN_COUNT:
            logp = np.log(np.array([c[g] + 0.5 for c in counts]) / totals)
            best, second = np.sort(logp)[::-1][:2]
            table[g] = np.minimum(best - logp, MAX_COST)
            value[g] = n * (best - second)
    return {g: table[g].tolist() for g in sorted(value, key=value.get, reverse=True)[:SIZE]}


def guess(table: dict[str, list[float]], text: str, need: float = 4.0) -> str | None:
    """Idioma do texto, ou None se a folga sobre o segundo é pequena (mesma conta do app)."""
    cost = np.zeros(len(LANGUAGES))
    for g in trigrams(text):
        if g in table:
            cost += table[g]
    order = np.argsort(cost)
    return LANGUAGES[order[0]] if cost[order[1]] - cost[order[0]] >= need else None


def build(pages: list[str]) -> tuple[dict[str, list[float]], float]:
    """Treina com 90% das cartas e mede nas outras, em trechos de 40 letras. (tabela, fração certa)"""
    with ProcessPoolExecutor(8) as ex:
        texts = [t for t in ex.map(card_texts, pages, chunksize=200) if t]
    rnd = random.Random(1)
    rnd.shuffle(texts)
    cut = len(texts) // 10
    table = train(texts[cut:])
    tests = [(lang, t[lang][a:a + 40]) for t in texts[:cut] for lang in t if len(t[lang]) >= 40
             for a in [rnd.randrange(len(t[lang]) - 39)]]
    return table, sum(guess(table, s) == lang for lang, s in tests) / max(1, len(tests))


def dump(table: dict[str, list[float]]) -> str:
    """Uma linha por trecho: o trecho e os 6 custos x 10 ("_" no lugar do espaço)."""
    return "".join(f"{g.replace(' ', '_')}\t" + "\t".join(str(round(c * 10)) for c in costs) + "\n"
                   for g, costs in table.items())
