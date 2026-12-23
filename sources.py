"""Dados baixados do YGOPRODeck e do Yugipedia, guardados em disco (data/cache).

Baixar tudo leva perto de uma hora por causa do ritmo que os sites pedem. Com o cache, uma
atualização busca só o que é novo ou venceu, e uma interrupção no meio não perde o que já veio.
"""
from __future__ import annotations

import json
import time
from pathlib import Path

import requests

import yugipedia
from editions import clean_set_name

API = "https://db.ygoprodeck.com/api/v7/"
REQ_INTERVAL = 0.1  # 10 consultas por segundo, metade do limite do YGOPRODeck
DAY = 86400.0


class JsonCache:
    """Um arquivo JSON por consulta; vence depois de max_days."""

    def __init__(self, folder: Path, max_days: float) -> None:
        self.folder, self.max_days = folder, max_days
        folder.mkdir(parents=True, exist_ok=True)

    def get(self, name: str, fetch):
        path = self.folder / f"{name}.json"
        if path.exists() and time.time() - path.stat().st_mtime < self.max_days * DAY:
            return json.loads(path.read_text(encoding="utf-8"))
        value = fetch()
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(value, ensure_ascii=False), encoding="utf-8")
        tmp.replace(path)
        return value


class PageCache:
    """Páginas do Yugipedia (título pedido -> [título final, texto]), uma por linha, com a data. Cresce
    por acréscimo: interromper no meio de milhares de páginas não perde as que já vieram."""

    def __init__(self, path: Path, max_days: float) -> None:
        self.path = path
        self.pages: dict[str, tuple[str, str | None]] = {}
        path.parent.mkdir(parents=True, exist_ok=True)
        if path.exists():
            limit = time.time() - max_days * DAY
            with path.open(encoding="utf-8") as f:
                for line in f:
                    ask, final, text, when = json.loads(line)
                    if when >= limit:
                        self.pages[ask] = (final, text)
                    else:
                        self.pages.pop(ask, None)

    def fetch(self, titles: list[str], progress=print) -> dict[str, tuple[str, str]]:
        """Páginas pedidas que existem. Um "#" no título viraria âncora de outra página ("Morphing Jar #2"
        abriria "Morphing Jar"): sai do pedido, como o Yugipedia faz nos títulos ("Morphing Jar 2")."""
        todo = [t for t in dict.fromkeys(titles) if t not in self.pages]
        if todo:
            with self.path.open("a", encoding="utf-8") as f:
                for batch in yugipedia.batches(todo):
                    asked = {t.replace("#", ""): t for t in batch}
                    got = yugipedia.pages(list(asked))
                    for clean, t in asked.items():
                        final, text = got.get(clean, (clean, None))
                        self.pages[t] = (final, text)
                        f.write(json.dumps([t, final, text, time.time()], ensure_ascii=False) + "\n")
                    f.flush()
                    progress(f"  Yugipedia: {sum(t in self.pages for t in todo)}/{len(todo)} páginas")
        return {t: self.pages[t] for t in titles if self.pages[t][1] is not None}


def _get(session: requests.Session, endpoint: str, **params):
    for attempt in range(4):
        try:
            r = session.get(API + endpoint, params=params, timeout=300)
            if r.status_code == 400:  # é assim que a API diz "nada encontrado"
                return []
            r.raise_for_status()
            js = r.json()
            return js["data"] if isinstance(js, dict) else js
        except (requests.RequestException, ValueError):
            if attempt == 3:
                raise
            time.sleep(5 * (attempt + 1))


def _slim(card: dict) -> dict:
    """Só o que a base usa (sem preços)."""
    return {"id": card["id"], "name": card["name"], "frameType": card.get("frameType", ""),
            "sets": [[s.get("set_name"), s.get("set_code"), s.get("set_rarity")] for s in card.get("card_sets", [])],
            "images": [im["id"] for im in card.get("card_images", [])]}


def ygoprodeck_cards(cache: JsonCache) -> list[dict]:
    """Todas as cartas do YGOPRODeck."""
    return cache.get("ygoprodeck", lambda: [_slim(c) for c in _get(requests.Session(), "cardinfo.php", misc="yes")])


def ygoprodeck_alt_sets(cache: JsonCache, cards: list[dict], progress=print) -> dict[str, list]:
    """Edições que só imprimiram a arte alternativa de uma carta: id da arte -> impressões.

    Na lista completa cada carta vem uma vez, com o id da arte principal; as alternativas aparecem só
    em card_images. Mas cada uma tem as PRÓPRIAS edições na API (ex.: Dark Magician 46986421 em
    "Yugi's Collector Box"). Uma consulta por id: com vários ids da mesma carta, a API devolve um só.
    """
    def fetch():
        session, out = requests.Session(), {}
        alts = sorted({i for c in cards for i in c["images"] if i != c["id"]})
        for n, alt in enumerate(alts, 1):
            for found in _get(session, "cardinfo.php", id=alt):
                out[str(alt)] = _slim(found)["sets"]
            time.sleep(REQ_INTERVAL)
            if n % 100 == 0:
                progress(f"  {n}/{len(alts)} artes alternativas")
        return out

    return cache.get("ygoprodeck_alternativas", fetch)


def release_dates(cache: JsonCache) -> dict[str, str]:
    """Data de lançamento de cada coleção no TCG, pelo nome e pelo prefixo de código (a mais antiga dele)."""
    out: dict[str, str] = {}
    for s in cache.get("ygoprodeck_colecoes", lambda: _get(requests.Session(), "cardsets.php")):
        date = s.get("tcg_date") or ""
        for key in (clean_set_name(s.get("set_name")), (s.get("set_code") or "").upper()):
            if key and date > "1999" and (key not in out or date < out[key]):
                out[key] = date
    return out


def wiki_lists(cache: JsonCache, progress=print) -> dict[str, str]:
    """Listas de edição do TCG no Yugipedia: título -> texto."""
    def fetch():
        titles = yugipedia.list_titles()
        out = {}
        for batch in yugipedia.batches(titles):
            out.update({final: text for final, text in yugipedia.pages(batch).values() if text})
            progress(f"  Yugipedia: {len(out)}/{len(titles)} listas")
        return out

    return cache.get("yugipedia_listas", fetch)
