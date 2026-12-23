"""Monta a base de cartas do TCG usada pelo app: cartas, edições, raridades, nomes e artes.

Uso:
    python build_index.py                  # usa o que já foi baixado há menos de 7 dias
    python build_index.py --validade 0     # baixa tudo de novo (perto de 1 h, no ritmo que os sites pedem)

Gera, na pasta data/:
    cards.json      cartas do TCG: nomes, senhas, edições com todas as raridades, imagens
    index.npz       hashes das artes que vão para o app
    language.tsv    tabela da detecção de idioma
    revisadas.txt   edições que ganharam raridades em relação à base anterior
    hashes.npz      todos os hashes já calculados (cache)
    cache/          respostas dos sites (cache)
    images/         artes baixadas (cache)
e, na pasta atual, os relatórios varredura_artes.csv, varredura_raridades.csv e cartas_faltando.csv.
Depois rode export_android.py para levar a base para o app.
"""
from __future__ import annotations

import argparse
import json
import re
import shutil
import zlib
from collections import defaultdict
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np

import artworks
import language_model
import rarities
import sources
import yugipedia
from editions import WIKI_CARD, WIKI_LIST, YGOPRODECK, Editions, split_code
from yugipedia import base_name, norm_name

NEW_ID = 990_000_000    # ids das cartas que só o Yugipedia tem e que não têm senha
PASSCODE = 100_000_000  # senhas impressas têm até 8 dígitos; ids maiores são inventados pelos sites
TOKEN = "Token (card)"  # a ficha genérica, com uma arte diferente em cada impressão


def new_card(card_id: int, name: str, frame: str, images: list[int]) -> dict:
    return {"id": card_id, "name": name, "frameType": frame, "names": {}, "other_names": [], "passcodes": [],
            "images": images, "wiki_images": [], "editions": []}


class Names:
    """Acha a carta pelo nome que uma fonte usa."""

    def __init__(self) -> None:
        self.exact: dict[str, str] = {}
        self.norm: dict[str, set[str]] = defaultdict(set)

    def add(self, name: str, key: str) -> None:
        self.exact.setdefault(name, key)
        self.norm[norm_name(name)].add(key)

    def find(self, name: str) -> str | None:
        if name in self.exact:
            return self.exact[name]
        found = self.norm.get(norm_name(name), set())
        return next(iter(found)) if len(found) == 1 else None


def parse_pages(texts: list[str]) -> list[dict | None]:
    if len(texts) < 500:
        return [yugipedia.parse_card(t) for t in texts]
    with ProcessPoolExecutor(8) as ex:
        return list(ex.map(yugipedia.parse_card, texts, chunksize=200))


def read_card_pages(cards: dict[str, dict], cache: sources.PageCache) -> dict[str, tuple[str, dict]]:
    """Página de cada carta do YGOPRODeck: pela senha ou, se a senha não abre uma página (o YGOPRODeck às
    vezes usa o id de uma arte alternativa), pelo nome. id -> (título, dados)."""
    out: dict[str, tuple[str, dict]] = {}
    asks = [lambda c: f"{c['id']:08d}" if c["id"] < PASSCODE else c["name"], lambda c: c["name"],
            lambda c: c["name"] + " (card)"]
    for ask in asks:
        want = {k: ask(c) for k, c in cards.items() if k not in out}
        found = cache.fetch(list(want.values()))
        keys = [k for k, t in want.items() if t in found]
        for k, page in zip(keys, parse_pages([found[want[k]][1] for k in keys])):
            if page:
                out[k] = (found[want[k]][0], page)
    return out


def apply_page(card: dict, title: str, page: dict, editions: Editions, variation: bool = False) -> None:
    """Junta à carta o que a página dela no Yugipedia traz. variation: é a página de uma variação da carta,
    que tem nome próprio e pode ter arte própria."""
    key = str(card["id"])
    for s in page["sets"]:
        editions.add(key, s["set_name"], s["set_code"], s["rarities"], WIKI_CARD)
    if not variation:
        card["names"] = page["names"]
        card["other_names"] += page["other_names"]
    if page["password"] and page["password"] < PASSCODE:
        card["passcodes"].append(page["password"])
    # As artes do YGOPRODeck já cobrem a carta de uma arte só; com mais de uma, confere todas as do TCG.
    arts = [f for f in page["arts"] if yugipedia.in_tcg(f)]
    if len(page["arts"]) > 1 or variation or not card["images"]:
        card["wiki_images"] += arts or ([] if card["images"] else page["arts"])
    # Carta nova: o YGOPRODeck usa uma tradução provisória até o nome oficial sair.
    if not variation and page["sets"] and norm_name(card["name"]) not in (norm_name(title), norm_name(base_name(title))):
        card["other_names"].append(card["name"])
        card["name"] = re.sub(r"\s*\(card\)$", "", title)


def add_unknown_names(cards: dict[str, dict], everything: dict[str, dict], names: Names, prints: dict[str, list[dict]],
                      editions: Editions, cache: sources.PageCache) -> list[tuple[str, str, str]]:
    """Nomes das listas de edição que não são de nenhuma carta conhecida. A página de cada um diz se é uma
    carta da base com outro nome (mesma senha), uma variação dela ("Dark Magician (Arkana)", que pode ter
    arte própria) ou uma carta que o YGOPRODeck não tem. Devolve o que ficou sem página."""
    by_password = {p: k for table in (everything, cards) for k, c in table.items() for p in [*c["images"], *c["passcodes"]]}
    missing = []
    found = cache.fetch(sorted(prints))
    for name, ps in sorted(prints.items()):
        title, text = found.get(name, (name, None))
        page = yugipedia.parse_card(text) if text else None
        if page is None:
            missing.append((name, ps[0]["set_code"], "sem página de carta no Yugipedia"))
            continue
        pw = page["password"]
        same = by_password.get(pw)
        key = same or names.find(title) or names.find(base_name(name))
        if key is None:
            card_id = pw if pw and pw < PASSCODE else NEW_ID + zlib.crc32(title.encode()) % 9_000_000
            key = str(card_id)
            cards[key] = new_card(card_id, re.sub(r"\s*\(card\)$", "", title), yugipedia.frame_type(page), [])
            names.add(title, key)
        cards.setdefault(key, everything.get(key))
        variation = norm_name(title) != norm_name(cards[key]["name"]) and (not same or bool(cards[key]["names"]))
        apply_page(cards[key], title, page, editions, variation)
        for p in ps:
            editions.add(key, p["set_name"], p["set_code"], p["rarities"], WIKI_LIST)
    return missing


def fetch_wiki_images(cards: dict[str, dict], hashes: artworks.HashCache, folder: Path) -> None:
    """Imagens do Yugipedia que faltam, 1 por segundo."""
    folder.mkdir(parents=True, exist_ok=True)
    files = sorted({f for c in cards.values() for f in c["wiki_images"]})
    todo = [f for f in files if f"yp:{f}" not in hashes and not (folder / f).exists()]
    if todo:
        print(f"  baixando {len(todo)} imagens do Yugipedia...")
        urls = yugipedia.image_urls(todo)
        for n, f in enumerate((f for f in todo if f in urls), 1):
            (folder / f).write_bytes(yugipedia.download(urls[f]))
            if n % 100 == 0:
                print(f"  {n}/{len(urls)}")
    bad = artworks.hash_files(hashes, {f"yp:{f}": folder / f for f in files if (folder / f).exists()})
    if bad:
        print("  imagens ilegíveis:", ", ".join(bad))


def write_csv(path: Path, header: str, rows: list[tuple]) -> None:
    """CSV com separador ";", para abrir no Excel em português."""
    lines = [header] + [";".join(str(v).replace(";", ",").replace("\n", " ") for v in r) for r in rows]
    path.write_text("\n".join(lines) + "\n", encoding="utf-8-sig")


class Previous:
    """A base anterior, para dizer o que a nova varredura achou de diferente."""

    def __init__(self, folder: Path) -> None:
        self.cards: dict[str, dict] = {}
        self.hashes: dict[str, list] = defaultdict(list)
        if not (folder / "cards.json").exists() or not (folder / "index.npz").exists():
            return
        self.cards = json.loads((folder / "cards.json").read_text(encoding="utf-8"))
        z = np.load(folder / "index.npz")
        for card_id, h in zip(z["card_ids"], z["hashes"]):
            self.hashes[str(card_id)].append(h)
        self._by_name = {norm_name(c["name"]): k for k, c in self.cards.items()}
        for f in ("cards.json", "index.npz"):
            shutil.copy2(folder / f, folder / ("anterior_" + f))

    def key(self, key: str, card: dict) -> str | None:
        """A mesma carta na base anterior: pelo id ou, para as que não têm senha (id inventado), pelo nome."""
        return key if key in self.cards else self._by_name.get(norm_name(card["name"]))


def settle_other_names(cards: dict[str, dict], old: Previous) -> None:
    """Junta aos outros nomes de cada carta os que a base anterior usava (há linhas salvas com eles) e tira os
    repetidos e os que hoje são de outra carta."""
    by_name = {norm_name(c["name"]): k for k, c in cards.items()}
    by_code = {(e["prefix"], e["number"]): k for k, c in cards.items() for e in c["editions"]}
    token = by_name.get(norm_name(TOKEN))
    for k, was in old.cards.items():
        now = k if k in cards else by_name.get(norm_name(was["name"]))
        if now is None:  # saiu da base: os códigos dela, se havia, são hoje de que carta?
            holders = {by_code[code] for code in _known_rarities(was) if code in by_code}
            now = holders.pop() if len(holders) == 1 else token if was["frameType"] == "token" else None
        if now:
            cards[now]["other_names"] += [was["name"], *was.get("other_names", [])]
    for c in cards.values():
        c["other_names"] = list({norm_name(n): n for n in c["other_names"] if norm_name(n) not in by_name}.values())
    print(f"{sum(len(c['other_names']) for c in cards.values())} outros nomes em inglês, de impressões antigas ou da base anterior.")


def _known_rarities(card: dict) -> dict[tuple[str, str], dict[str, set]]:
    """(prefixo, número) -> letras de idioma -> raridades. Até a versão 1.3 a base as separava por idioma, e
    o app só oferecia as do idioma lido no código."""
    out = defaultdict(lambda: defaultdict(set))
    for e in card.get("editions", []):
        out[(e["prefix"], e["number"])][e["letters"][0]] |= set(e["rarities"])
    for s in card.get("card_sets", []):  # formato da base até a versão 1.3
        parts = split_code(s.get("set_code") or "")
        rarity = rarities.canonical(s.get("set_rarity"))
        if parts and rarity:
            out[(parts[0], parts[2])][parts[1]].add(rarity)
    return out


def report_changes(old: Previous, cards: dict, chosen: dict, folder: Path) -> list[str]:
    """Relatórios do que faltava na base anterior: artes que o app não reconhecia e raridades. Devolve as
    edições que ganharam raridades ("SBC2|A05")."""
    arts, gained, revised = [], [], set()
    for k, c in cards.items():
        before = old.key(k, c)
        had = old.hashes.get(before, [])
        for key, h in chosen[k]:
            if not had or min(artworks.distance(h, o) for o in had) > artworks.OTHER_ART:
                arts.append((c["name"], c["editions"][0]["prefix"], key.split(":", 1)[1],
                             "arte que faltava" if had else "carta nova"))
        if before is None:
            continue
        knew = _known_rarities(old.cards[before])
        for (prefix, number), by_letters in sorted(_known_rarities(c).items()):
            now = set().union(*by_letters.values())
            for letters, was in knew.get((prefix, number), {}).items():
                if now - was:
                    revised.add(f"{prefix}|{number}")
                    gained.append((f"{prefix}-{letters}{number}", c["name"], " / ".join(rarities.in_order(was)),
                                   " / ".join(rarities.in_order(now))))
    write_csv(folder / "varredura_artes.csv", "carta;exemplo de edição;imagem;situação", sorted(arts))
    write_csv(folder / "varredura_raridades.csv", "código;carta;antes;agora", sorted(gained))
    print(f"Artes que a base anterior não reconhecia: {len(arts)} (varredura_artes.csv)")
    print(f"Edições com raridade que faltava: {len(gained)} (varredura_raridades.csv)")
    return sorted(revised)


def collect(cache: sources.JsonCache, pages: sources.PageCache) -> tuple[dict[str, dict], Editions, list[tuple]]:
    """As cartas do TCG e suas impressões, em todas as fontes. O terceiro valor é o que ficou sem página."""
    print("Cartas do YGOPRODeck...")
    listed = sources.ygoprodeck_cards(cache)
    alt_sets = sources.ygoprodeck_alt_sets(cache, listed)
    everything: dict[str, dict] = {}
    editions = Editions()
    for c in listed:
        key = str(c["id"])
        everything[key] = new_card(c["id"], c["name"], c["frameType"], c["images"])
        for s in c["sets"] + [s for i in c["images"] if i != c["id"] for s in alt_sets.get(str(i), [])]:
            editions.add(key, s[0], s[1], [s[2]], YGOPRODECK)

    print(f"{len(everything)} cartas. Listas de edição e páginas de carta do Yugipedia...")
    prints = [p for title, text in sources.wiki_lists(cache).items() for p in yugipedia.parse_set_list(title, text)]
    prints = [p for p in prints if split_code(p["set_code"]) and not p["name"].endswith("(Rush Duel)")]
    # Só interessam as cartas do TCG: as que têm alguma impressão nele, em qualquer das fontes.
    listed_names = {norm_name(p["name"]) for p in prints}
    in_tcg = {str(c["id"]) for c in listed if c["sets"]}
    cards = {k: c for k, c in everything.items() if k in in_tcg or norm_name(c["name"]) in listed_names}
    names = Names()
    for k, c in cards.items():
        names.add(c["name"], k)
    for k, (title, page) in read_card_pages(cards, pages).items():
        apply_page(cards[k], title, page, editions)
        names.add(title, k)
    unknown: dict[str, list[dict]] = defaultdict(list)
    for p in prints:
        key = names.find(p["name"])
        if key:
            editions.add(key, p["set_name"], p["set_code"], p["rarities"], WIKI_LIST)
        else:
            unknown[p["name"]].append(p)
    missing = add_unknown_names(cards, everything, names, unknown, editions, pages)
    token = names.find(TOKEN)
    if token:
        gallery = pages.fetch(["Card Gallery:" + TOKEN]).get("Card Gallery:" + TOKEN)
        cards[token]["wiki_images"] += yugipedia.gallery_files(gallery[1]) if gallery else []
    return cards, editions, missing


def attach_editions(cards: dict[str, dict], editions: Editions, dates: dict[str, str]) -> None:
    """Põe em cada carta as edições já juntadas, e tira as cartas sem nenhuma edição do TCG."""
    print("Juntando edições e raridades...")
    for key, eds in editions.build().items():
        cards[key]["editions"] = [
            {"prefix": e.prefix, "number": e.number, "set_name": e.set_name, "rarities": list(e.rarities),
             "letters": list(e.letters), "date": dates.get(e.set_name) or dates.get(e.prefix, "")} for e in eds]
    for k in [k for k, c in cards.items() if not c["editions"]]:
        del cards[k]
    for c in cards.values():
        c["passcodes"] = sorted({p for p in c["passcodes"] + c["images"] + [c["id"]] if p < PASSCODE})
        c["wiki_images"] = list(dict.fromkeys(c["wiki_images"]))
    total = sum(len(c["editions"]) for c in cards.values())
    several = sum(len(e["rarities"]) > 1 for c in cards.values() for e in c["editions"])
    print(f"{len(cards)} cartas do TCG, {total} edições, {several} delas em mais de uma raridade.")
    print(f"  {len(editions.rejected)} códigos que alguma fonte dava à carta errada; ignorados "
          f"{sum(editions.junk.values())} textos que não são raridade ({', '.join(editions.junk)})")


def choose_arts(cards: dict[str, dict], hashes: artworks.HashCache, images: Path) -> dict[str, list[tuple]]:
    """Baixa o que falta e escolhe os hashes de cada carta: id -> [(imagem, hash)]."""
    print("Artes...")
    artworks.fetch_ygoprodeck(hashes, [i for c in cards.values() for i in c["images"]], images)
    fetch_wiki_images(cards, hashes, images / "yugipedia")
    swapped = artworks.swapped_crops(cards, hashes)
    for key, shows in swapped.items():
        print(f"  recorte trocado no YGOPRODeck: {key} mostra {shows}")
    return {k: artworks.select(c, hashes, set(swapped)) for k, c in cards.items()}


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", type=Path, default=Path("data"))
    ap.add_argument("--validade", type=float, default=7, metavar="DIAS",
                    help="usa o que já foi baixado há menos de tantos dias (padrão: 7)")
    ap.add_argument("--relatorios", type=Path, default=Path("."), metavar="PASTA")
    args = ap.parse_args()
    out: Path = args.out
    images = out / "images"
    images.mkdir(parents=True, exist_ok=True)
    cache = sources.JsonCache(out / "cache", args.validade)
    pages = sources.PageCache(out / "cache" / "yugipedia_paginas.jsonl", args.validade)

    cards, editions, missing = collect(cache, pages)
    attach_editions(cards, editions, sources.release_dates(cache))
    chosen = choose_arts(cards, artworks.HashCache(out / "hashes.npz"), images)

    old = Previous(out)
    settle_other_names(cards, old)
    (out / "cards.json").write_text(json.dumps(cards, ensure_ascii=False), encoding="utf-8")
    flat = [(key, k, h) for k, hs in chosen.items() for key, h in hs]
    np.savez_compressed(out / "index.npz", keys=np.array([f[0] for f in flat]), card_ids=np.array([f[1] for f in flat]),
                        hashes=np.array([f[2] for f in flat], dtype=np.uint8))
    no_art = [(c["name"], c["editions"][0]["prefix"], "sem imagem em nenhuma fonte") for k, c in cards.items()
              if not chosen[k]]
    print(f"Base pronta em {out}/: {len(flat)} artes de {len(cards) - len(no_art)} cartas.")

    table, right = language_model.build([text for _, text in pages.pages.values() if text])
    (out / "language.tsv").write_text(language_model.dump(table), encoding="utf-8", newline="\n")
    print(f"Detecção de idioma: {right:.1%} de acerto em trechos de 40 letras.")

    write_csv(args.relatorios / "cartas_faltando.csv", "carta;exemplo de código;motivo", sorted(no_art) + missing)
    print(f"{len(no_art)} cartas sem arte e {len(missing)} nomes sem página (cartas_faltando.csv)")
    if old.cards:
        revised = report_changes(old, cards, chosen, args.relatorios)
        (out / "revisadas.txt").write_text("".join(r + "\n" for r in revised), encoding="utf-8")


if __name__ == "__main__":
    main()
