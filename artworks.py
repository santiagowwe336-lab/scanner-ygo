"""Artes das cartas: de onde vêm, como viram hash e quais entram no app.

Cada arte é conferida por mais de uma fonte, porque nenhuma é perfeita:
    a:<id>       arte recortada do YGOPRODeck (alguns recortes estão trocados entre cartas)
    f:<id>       a carta inteira do YGOPRODeck, de onde se recorta a mesma caixa que o app recorta
    yp:<arquivo> impressão real da carta no Yugipedia (artes alternativas que o YGOPRODeck não tem)
"""
from __future__ import annotations

import io
import time
from collections import defaultdict
from concurrent.futures import ProcessPoolExecutor, ThreadPoolExecutor
from pathlib import Path

import numpy as np
import requests
from PIL import Image

from ygo_common import CARD_H, CARD_W, card_hashes, hash_bits, pendulum_visible

IMG_CROPPED = "https://images.ygoprodeck.com/images/cards_cropped/{}.jpg"
IMG_SMALL = "https://images.ygoprodeck.com/images/cards_small/{}.jpg"
REQ_INTERVAL = 0.1  # 10 imagens por segundo, metade do limite do YGOPRODeck

#: Hash a menos desta distância de outro já escolhido da mesma carta não acrescenta nada.
SAME = 0.06
#: Acima disto o app não reconhece (ScanEngine.Params.limite): é outra arte.
OTHER_ART = 0.30
#: Até aqui são claramente a mesma arte.
SAME_ART = 0.15


def distance(a: np.ndarray, b: np.ndarray) -> float:
    """Fração de bits diferentes entre dois hashes empacotados."""
    return int(np.bitwise_count(a ^ b).sum()) / (a.size * 8)


class HashCache:
    """Hashes já calculados, pela chave da imagem. Uma imagem pode ter mais de um hash."""

    def __init__(self, path: Path) -> None:
        self.path = path
        self.data: dict[str, np.ndarray] = {}
        self._dirty = False
        if path.exists():
            z = np.load(path)
            grouped = defaultdict(list)
            for k, h in zip(z["keys"], z["hashes"]):
                grouped[str(k)].append(h)
            self.data = {k: np.array(v, dtype=np.uint8) for k, v in grouped.items()}

    def __contains__(self, key: str) -> bool:
        return key in self.data

    def __getitem__(self, key: str) -> np.ndarray:
        return self.data[key]

    def put(self, key: str, hashes) -> None:
        self.data[key] = np.array(hashes, dtype=np.uint8)
        self._dirty = True

    def save(self) -> None:
        if not self._dirty:
            return
        keys = [k for k, v in self.data.items() for _ in v]
        tmp = self.path.with_suffix(".tmp.npz")
        np.savez_compressed(tmp, keys=np.array(keys), hashes=np.concatenate(list(self.data.values())))
        tmp.replace(self.path)
        self._dirty = False


def _hash_image(key: str, data: bytes) -> list[np.ndarray]:
    """Hashes de uma imagem: um por caixa de arte (normal e Pêndulo) se é a carta inteira; se é só a
    arte, o dela e o da parte de cima (a que aparece numa carta Pêndulo)."""
    img = Image.open(io.BytesIO(data)).convert("RGB")
    ratio = img.width / img.height
    whole = key.startswith("f:") or (key.startswith("yp:") and abs(ratio - CARD_W / CARD_H) < 0.1)
    if key.startswith("yp:") and not whole and ratio < 0.9:
        raise ValueError("nem carta inteira nem arte: foto com fundo em volta")
    bits = card_hashes(img) if whole else [hash_bits(img), hash_bits(pendulum_visible(img))]
    return [np.packbits(b) for b in bits]


def _hash_file(task: tuple[str, str]) -> tuple[str, list | None]:
    try:
        return task[0], _hash_image(task[0], Path(task[1]).read_bytes())
    except Exception:  # imagem corrompida
        return task[0], None


def hash_files(cache: HashCache, files: dict[str, Path], workers: int = 8) -> list[str]:
    """Calcula os hashes de imagens que já estão no disco. Devolve as chaves das ilegíveis."""
    todo = [(k, str(p)) for k, p in files.items() if k not in cache]
    if not todo:
        return []
    if len(todo) < 200:
        done = map(_hash_file, todo)
    else:
        with ProcessPoolExecutor(workers) as ex:
            done = list(ex.map(_hash_file, todo, chunksize=32))
    bad = []
    for key, hs in done:
        if hs is None:
            bad.append(key)
        else:
            cache.put(key, hs)
    cache.save()
    return bad


def fetch_ygoprodeck(cache: HashCache, image_ids: list[int], img_dir: Path, progress=print) -> None:
    """Recorte (guardado em img_dir) e carta inteira (só o hash) de cada imagem do YGOPRODeck."""
    session = requests.Session()
    crops = {f"a:{i}": img_dir / f"{i}.jpg" for i in image_ids}
    hash_files(cache, {k: p for k, p in crops.items() if p.exists()})
    jobs = [(f"a:{i}", IMG_CROPPED.format(i)) for i in image_ids if f"a:{i}" not in cache]
    jobs += [(f"f:{i}", IMG_SMALL.format(i)) for i in image_ids if f"f:{i}" not in cache]
    if not jobs:
        return
    progress(f"  baixando {len(jobs)} imagens do YGOPRODeck...")
    start = time.monotonic()

    def one(n_job):
        n, (key, url) = n_job
        time.sleep(max(0.0, start + n * REQ_INTERVAL - time.monotonic()))
        try:
            r = session.get(url, timeout=30)
            if r.status_code != 404:
                r.raise_for_status()
                hs = _hash_image(key, r.content)
                if key in crops:
                    crops[key].write_bytes(r.content)
                return key, hs
        except (requests.RequestException, OSError) as e:
            progress(f"  falhou {url}: {e}")
        return key, None

    with ThreadPoolExecutor(8) as ex:
        for n, (key, hs) in enumerate(ex.map(one, enumerate(jobs)), 1):
            if hs is not None:
                cache.put(key, hs)
            if n % 1000 == 0:
                progress(f"  {n}/{len(jobs)}")
                cache.save()
    cache.save()


def swapped_crops(cards: dict[str, dict], cache: HashCache) -> dict[str, str]:
    """Recortes trocados: o recorte a:<id> não se parece com nenhuma impressão da própria carta, e sim com
    OUTRA carta. (Só não bater com f:<id> não basta: o recorte de Toon World é a arte original dela, que a
    imagem inteira do YGOPRODeck já não mostra.) Devolve chave do recorte -> nome da carta que ele mostra."""
    owner = {i: c for c in cards.values() for i in c["images"]}
    ids = [i for i in owner if f"f:{i}" in cache]
    if not ids:
        return {}
    full = np.array([cache[f"f:{i}"][0] for i in ids])
    out = {}
    for i in ids:
        own = [f"f:{i}"] + [f"yp:{f}" for f in owner[i]["wiki_images"] if f"yp:{f}" in cache]
        if f"a:{i}" not in cache or min(distance(cache[f"a:{i}"][0], h) for k in own for h in cache[k]) <= OTHER_ART:
            continue
        d = np.bitwise_count(full ^ cache[f"a:{i}"][0]).sum(1) / 512
        j = int(d.argmin())
        if d[j] <= SAME_ART and owner[ids[j]]["name"] != owner[i]["name"]:
            out[f"a:{i}"] = owner[ids[j]]["name"]
    return out


def select(card: dict, cache: HashCache, skip: set[str]) -> list[tuple[str, np.ndarray]]:
    """Hashes da carta que vão para o app: (chave da imagem, hash), sem repetir a mesma arte."""
    box = 1 if "pendulum" in card["frameType"] else 0  # caixa da arte no layout desta carta
    out: list[tuple[str, np.ndarray]] = []
    keys = [f"f:{i}" for i in card["images"]] + [f"a:{i}" for i in card["images"]]
    for key in keys + [f"yp:{f}" for f in card["wiki_images"]]:
        if key not in cache or key in skip:
            continue
        h = cache[key][min(box, len(cache[key]) - 1)]
        if all(distance(h, other) > SAME for _, other in out):
            out.append((key, h))
    return out
