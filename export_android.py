"""Exporta a base (data/) para os arquivos que vão dentro do app Android.

Uso:
    python export_android.py            # depois de python build_index.py

Gera em android/app/src/main/assets (formatos lidos por app/ygoscanner/core/Catalog.java):
    sets.tsv       coleções: prefixo, nome, letras de idioma, data
    rarities.txt   raridades, das mais comuns às mais raras
    cards.tsv      cartas: id, nome, moldura, senhas, nome em cada idioma, outros nomes em inglês, edições
    hashes.bin     hash de cada arte e a carta dela
    language.tsv   detecção de idioma (language_model.py)
    revised.txt    edições que ganharam raridades desde a versão 1.3 (o app oferece conferi-las)
    info.txt       data da base, cartas, artes
"""
from __future__ import annotations

import argparse
import json
import shutil
import struct
from datetime import date
from pathlib import Path

import numpy as np

import rarities

LANGUAGES = ("PT", "SP", "FR", "DE", "IT")  # ordem de app.ygoscanner.core.Language, depois do inglês


def clean(v) -> str:
    return " ".join(str("" if v is None else v).split())


def write(path: Path, lines: list[str]) -> None:
    path.write_text("".join(line + "\n" for line in lines), encoding="utf-8", newline="\n")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--data", type=Path, default=Path("data"))
    ap.add_argument("--out", type=Path, default=Path("android/app/src/main/assets"))
    args = ap.parse_args()
    out: Path = args.out
    out.mkdir(parents=True, exist_ok=True)

    cards = json.loads((args.data / "cards.json").read_text(encoding="utf-8"))
    idx = np.load(args.data / "index.npz")

    sets: dict[tuple, int] = {}
    lines = []
    for c in cards.values():
        eds = []
        for e in c["editions"]:
            row = (e["prefix"], clean(e["set_name"]), ",".join(x or "-" for x in e["letters"]), e["date"])
            n = sets.setdefault(row, len(sets))
            eds.append(f"{n}:{e['number']}:" + ".".join(str(rarities.ORDER.index(r)) for r in e["rarities"]))
        names = [clean(c["names"].get(k)) for k in LANGUAGES]
        lines.append("\t".join([str(c["id"]), clean(c["name"]), c["frameType"], ",".join(map(str, c["passcodes"])),
                                *("" if n == clean(c["name"]) else n for n in names),
                                "|".join(map(clean, c["other_names"])), ";".join(eds)]))
    write(out / "sets.tsv", ["\t".join(row) for row in sets])
    write(out / "rarities.txt", rarities.ORDER)
    write(out / "cards.tsv", lines)
    shutil.copy2(args.data / "language.tsv", out / "language.tsv")
    revised = args.data / "revisadas.txt"
    write(out / "revised.txt", revised.read_text(encoding="utf-8").split() if revised.exists() else [])

    pos = {cid: i for i, cid in enumerate(cards)}
    hashes = idx["hashes"]
    assert hashes.shape[1] == 64, hashes.shape
    with open(out / "hashes.bin", "wb") as f:
        f.write(b"YGOH" + struct.pack(">iii", 1, len(hashes), 64))
        for cid, h in zip(idx["card_ids"], hashes):
            f.write(struct.pack(">i", pos[str(cid)]) + h.tobytes())

    write(out / "info.txt", [f"{date.today():%d/%m/%Y}", str(len(cards)), str(len(hashes))])
    size = sum(p.stat().st_size for p in out.iterdir()) / 1e6
    print(f"{len(cards)} cartas, {len(sets)} coleções, {len(hashes)} artes -> {out} ({size:.1f} MB)")


if __name__ == "__main__":
    main()
