"""Hash perceptual das artes, igual ao que o app calcula (app/ygoscanner/core/CardHasher.java).

A carta é normalizada para 421x614 px (proporção oficial 59x86 mm); a arte fica numa caixa
fixa nesse layout. O app reproduz este cálculo bit a bit em Java.
"""
from __future__ import annotations

import imagehash
import numpy as np
from PIL import Image

CARD_W, CARD_H = 421, 614

# [SUPOSIÇÃO] Caixa da arte no layout padrão (x0, y0, x1, y1) em 421x614.
ART_BOX = (50, 111, 371, 432)
# Arte de cartas Pêndulo é mais larga e baixa.
ART_BOX_PENDULUM = (28, 108, 393, 382)
# Na carta Pêndulo só aparece o topo da arte (o resto fica atrás da caixa de efeito de
# Pêndulo), mas a API entrega a arte inteira. O índice guarda também o hash desse topo.
PENDULUM_VISIBLE_RATIO = (ART_BOX_PENDULUM[2] - ART_BOX_PENDULUM[0]) / (ART_BOX_PENDULUM[3] - ART_BOX_PENDULUM[1])

HASH_SIZE = 16  # 16x16 = 256 bits por hash


def pendulum_visible(img: Image.Image) -> Image.Image:
    """Parte de cima da arte inteira de uma carta Pêndulo, a que aparece impressa na carta."""
    w, h = img.size
    return img.crop((0, 0, w, min(h, round(w / PENDULUM_VISIBLE_RATIO))))


def hash_bits(img: Image.Image) -> np.ndarray:
    """Concatena pHash + dHash (512 bits) como vetor booleano."""
    img = img.convert("RGB")
    p = imagehash.phash(img, hash_size=HASH_SIZE).hash.ravel()
    d = imagehash.dhash(img, hash_size=HASH_SIZE).hash.ravel()
    return np.concatenate([p, d]).astype(bool)


def card_hashes(card: Image.Image) -> list[np.ndarray]:
    """Hashes de uma imagem da carta INTEIRA (quando não há a arte recortada): a carta é levada
    para 421x614 e recortada nas mesmas caixas (normal e Pêndulo) que o app recorta da câmera.
    Serve para qualquer layout (Skill cards, tokens), já que o app testa as duas caixas."""
    img = card.convert("RGB").resize((CARD_W, CARD_H), Image.LANCZOS)
    return [hash_bits(img.crop(ART_BOX)), hash_bits(img.crop(ART_BOX_PENDULUM))]
