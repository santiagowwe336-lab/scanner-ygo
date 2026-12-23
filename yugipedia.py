"""Consulta e leitura do Yugipedia (https://yugipedia.com), a wiki da comunidade (conteúdo CC BY-SA).

O YGOPRODeck (fonte principal da base) às vezes não lista uma edição, uma raridade ou uma arte
alternativa, ou nem tem a carta. O Yugipedia completa com:
    listas de edição    "Set Card Lists:<edição> (TCG-PT)": uma linha por carta,
                        "DUAD-PT081; Buio the Dawn's Light; Common"
    páginas de carta    senha (passcode), nomes em cada idioma, todas as artes e todas as impressões
    imagens             a impressão real de cada arte

A primeira metade do arquivo consulta o site; a segunda só interpreta textos (sem rede).
"""
from __future__ import annotations

import html
import re
import time
import unicodedata

import requests

API = "https://yugipedia.com/api.php"
PAUSE = 1.0                 # o Yugipedia pede calma com robôs: 1 consulta por segundo
BATCH = 50                  # títulos por consulta
LISTS_NAMESPACE = 3006      # "Set Card Lists"
# Todas as regiões do TCG. As primeiras edições europeias têm prefixo próprio (LOB em francês é
# LDD-F001; Labyrinth of Nightmare em italiano é LDI-I046), que só aparece nas listas da região.
REGIONS = ("EN", "NA", "EU", "AU", "PT", "SP", "FR", "FC", "DE", "IT")

#: Idiomas do TCG além do inglês: letras do código atual -> campo do nome na página da carta.
NAME_FIELDS = {"PT": "pt_name", "SP": "es_name", "FR": "fr_name", "DE": "de_name", "IT": "it_name"}


# ---------------------------------------------------------------------------------------- consultas

_session = requests.Session()
_session.headers["User-Agent"] = "card-database-builder/1.0"  # genérico de propósito: não identifica quem usa
_last = 0.0


def _get(url: str, **params) -> requests.Response:
    """Uma consulta, no ritmo que o site pede, tentando de novo se a rede falhar."""
    global _last
    for attempt in range(5):
        time.sleep(max(0.0, _last + PAUSE - time.monotonic()))
        _last = time.monotonic()
        try:
            r = _session.get(url, params=params or None, timeout=120)
            r.raise_for_status()
            return r
        except requests.RequestException:
            if attempt == 4:
                raise
            time.sleep(10 * (attempt + 1))
    raise AssertionError


def _query(**params) -> dict:
    js = _get(API, action="query", format="json", formatversion="2", **params).json()
    if "error" in js:
        raise RuntimeError(f"Yugipedia: {js['error'].get('info', js['error'])}")
    return js


def batches(items: list, size: int = BATCH):
    for i in range(0, len(items), size):
        yield items[i:i + size]


def list_titles() -> list[str]:
    """Títulos das listas de edição de todas as regiões do TCG."""
    titles, cont = [], {}
    while True:
        js = _query(list="allpages", apnamespace=LISTS_NAMESPACE, aplimit=500, **cont)
        titles += [p["title"] for p in js["query"]["allpages"]]
        if "continue" not in js:
            return [t for t in titles if t.endswith(tuple(f"(TCG-{r})" for r in REGIONS))]
        cont = js["continue"]


def _resolve(q: dict, titles: list[str]) -> dict[str, str]:
    """Título pedido -> título final (depois de normalizar e seguir redirecionamentos)."""
    step = {n["from"]: n["to"] for n in q.get("normalized", [])}
    redir = {n["from"]: n["to"] for n in q.get("redirects", [])}
    out = {}
    for t in titles:
        f = step.get(t, t)
        out[t] = redir.get(f, f)
    return out


def pages(titles: list[str]) -> dict[str, tuple[str, str | None]]:
    """Até BATCH páginas: título pedido -> (título final, texto; None se não existe)."""
    q = _query(prop="revisions", rvprop="content", rvslots="main", redirects=1, titles="|".join(titles))["query"]
    texts = {p["title"]: p["revisions"][0]["slots"]["main"]["content"] for p in q.get("pages", []) if "revisions" in p}
    return {t: (final, texts.get(final)) for t, final in _resolve(q, titles).items()}


def image_urls(files: list[str]) -> dict[str, str]:
    """Nome do arquivo de imagem -> endereço da imagem original (a API não serve miniaturas a robôs)."""
    out = {}
    for batch in batches(["File:" + f for f in files]):
        q = _query(prop="imageinfo", iiprop="url", titles="|".join(batch))["query"]
        urls = {p["title"]: p["imageinfo"][0]["url"] for p in q.get("pages", []) if p.get("imageinfo")}
        for t, final in _resolve(q, batch).items():
            if final in urls:
                out[t[len("File:"):]] = urls[final]
    return out


def download(url: str) -> bytes:
    return _get(url).content


# ----------------------------------------------------------------------------------- listas de edição

def _set_list_bodies(text: str):
    """Conteúdo de cada {{Set list|...}}, respeitando predefinições aninhadas."""
    text = text.replace("{{=}}", "=").replace("{{!}}", "¦")
    for m in re.finditer(r"\{\{\s*Set list\s*\|", text, re.I):
        depth, i = 1, m.end()
        while i < len(text) and depth:
            if text.startswith("{{", i):
                depth, i = depth + 1, i + 2
            elif text.startswith("}}", i):
                depth, i = depth - 1, i + 2
            else:
                i += 1
        yield text[m.end():i - 2]


def _split(field: str) -> list[str]:
    return [x.strip() for x in field.split(",") if x.strip()]


def parse_set_list(title: str, text: str) -> list[dict]:
    """Linhas "código; nome; raridades" de cada {{Set list}} da página. Sem raridade na linha, vale a
    padrão da lista; sem nenhuma das duas, fica sem (outra fonte pode saber)."""
    set_name = re.sub(r"\s*\((TCG|OCG)-[A-Z]+\)$", "", re.sub(r"^Set Card Lists:", "", title))
    out = []
    for content in _set_list_bodies(text):
        *params, body = content.split("|")
        options = {k.strip().lower(): v.strip() for k, _, v in (p.partition("=") for p in params)}
        default = _split(options.get("rarities", ""))
        for line in body.splitlines():
            f = [x.strip() for x in line.split("//", 1)[0].split(";")]
            if len(f) < 2 or "-" not in f[0]:
                continue
            name = clean_name(re.sub(r"\{\{[^{}]*\}\}", "", f[1].replace("¦", "|")))  # notas em predefinição
            if name:
                out.append({"set_name": set_name, "set_code": f[0].upper(), "name": name,
                            "rarities": _split(f[2]) if len(f) > 2 and f[2] else default})
    return out


# ----------------------------------------------------------------------------------- páginas de carta

#: Região de uma imagem de carta pelo nome do arquivo: "DarkMagician-RA05-EN-UR-1E.png".
_FILE_REGION = re.compile(r"-(EN|NA|EU|AU|PT|SP|FR|FC|DE|IT|JP|JA|KR|AE|TC|SC)-")


def in_tcg(file: str) -> bool:
    """A imagem é de uma impressão do TCG (e não japonesa, coreana, asiática ou só a arte solta)?"""
    m = _FILE_REGION.search(file)
    return bool(m) and m.group(1) in REGIONS


def _fields(text: str) -> dict[str, str]:
    """Campos "| nome = valor" do {{CardTable2}}, inclusive em várias linhas (até o próximo "| nome =")."""
    m = re.search(r"\{\{\s*CardTable2\b", text)
    if not m:
        return {}
    out = {}
    for f in re.finditer(r"^\|\s*(\w+)\s*=(.*?)(?=^\|\s*\w+\s*=|^\}\})", text[m.end():], re.M | re.S):
        out.setdefault(f.group(1).lower(), f.group(2).strip())
    return out


def plain(value: str) -> str:
    """Texto sem marcação da wiki: comentários, notas, predefinições, links, tags, negrito e itálico."""
    v = re.sub(r"<!--.*?-->", "", value, flags=re.S)
    v = re.sub(r"<ref[^>]*/>|<ref.*?</ref>", "", v, flags=re.S)
    v = re.sub(r"\{\{\s*(?:Ruby|lang|nihongo)\s*\|([^|{}]*)[^{}]*\}\}", r"\1", v, flags=re.I)
    v = re.sub(r"\{\{[^{}]*\}\}", "", v)
    v = re.sub(r"\[\[(?:[^\[\]|]*\|)?([^\[\]|]*)\]\]", r"\1", v)
    v = re.sub(r"<[^>]*>", " ", v)
    return clean_name(html.unescape(v).replace("'''", "").replace("''", ""))


def _arts(value: str) -> list[str]:
    """Imagem de cada arte do campo "image": uma por linha, "2; Carta-RA03-EN-PlScR-1E.png; Carta-artwork.png"
    (só "Carta-RA03-EN-C-1E.png" quando a carta tem uma arte). A primeira imagem é a da carta impressa."""
    out = []
    for line in re.sub(r"<!--.*?-->", "", value, flags=re.S).splitlines():
        m = re.search(r"[^;|=\[\]{}]+?\.(?:png|jpe?g|gif)", line, re.I)
        if m:
            out.append(m.group().strip())
    return list(dict.fromkeys(out))


def _other_names(value: str) -> list[str]:
    """Outros nomes em inglês do campo "alt_name", um por linha: "Harpie's Brother" é o que está impresso nas
    primeiras "Sky Scout". O que vem em japonês não interessa."""
    value = re.sub(r"<!--.*?-->|<ref[^>]*/>|<ref.*?</ref>", "", value, flags=re.S)
    names = [plain(re.sub(r"^[*\s]+", "", v)) for v in re.split(r"<br\s*/?>|\n", value)]
    return [n for n in names if re.fullmatch(r"[\x20-\x7e\u00c0-\u00ff\u0391-\u03c9\u2605\u2606]+", n)]


def _printings(fields: dict[str, str]) -> list[dict]:
    """Impressões do TCG listadas na página: "RA03-EN080; Quarter Century Bonanza; Platinum Secret Rare, ..."."""
    out = []
    for region in REGIONS:
        for line in fields.get(region.lower() + "_sets", "").splitlines():
            f = [x.strip() for x in re.sub(r"<!--.*?-->", "", line).split("//", 1)[0].split(";")]
            if len(f) >= 2 and "-" in f[0] and f[1]:
                out.append({"set_name": plain(f[1]), "set_code": f[0].upper(),
                            "rarities": _split(f[2]) if len(f) > 2 else []})
    return out


def parse_card(text: str) -> dict | None:
    """Página de uma carta: senha, artes, nomes nos idiomas do TCG, outros nomes em inglês, impressões e tipo.
    None se a página não é de carta."""
    f = _fields(text or "")
    if not f:
        return None
    password = re.sub(r"\D", "", f.get("password", ""))
    names = {lang: plain(f.get(field, "")) for lang, field in NAME_FIELDS.items()}
    return {"password": int(password) if password else None, "arts": _arts(f.get("image", "")),
            "names": {k: v for k, v in names.items() if v}, "other_names": _other_names(f.get("alt_name", "")),
            "sets": _printings(f),
            "types": f.get("types", ""), "card_type": f.get("card_type", "")}


def frame_type(card: dict) -> str:
    """Moldura da carta, nos nomes que o YGOPRODeck usa ("effect", "xyz_pendulum", "skill"...)."""
    t = re.findall(r"\w+", (card["types"] + " " + card["card_type"]).lower())  # palavras inteiras: "Spellcaster" não é "Spell"
    for word in ("skill", "token", "spell", "trap", "link", "xyz", "synchro", "fusion", "ritual"):
        if word in t:
            return word + ("_pendulum" if "pendulum" in t and word not in ("skill", "token", "spell", "trap") else "")
    if "pendulum" in t:
        return "effect_pendulum"
    return "normal" if "normal" in t else "effect"


def gallery_files(text: str) -> list[str]:
    """Imagens do TCG numa página de galeria ("Card Gallery:Token (card)")."""
    found = re.findall(r"^\s*(?:File:)?([^\s|\[\]{}<>;]+\.(?:png|jpe?g|gif))", text or "", re.M | re.I)
    return [f for f in dict.fromkeys(found) if in_tcg(f)]


# ---------------------------------------------------------------------------------------------- nomes

_GREEK = {"α": "alpha", "β": "beta", "γ": "gamma", "δ": "delta", "ω": "omega", "Ω": "omega", "λ": "lambda",
          "π": "pi", "σ": "sigma", "ψ": "psi", "μ": "mu", "θ": "theta", "ζ": "zeta", "ξ": "xi", "∀": "a"}


def clean_name(name: str) -> str:
    """Sem caracteres invisíveis (a wiki tem alguns colados nos nomes) nem espaços repetidos."""
    return re.sub(r"\s+", " ", re.sub("[\u200b-\u200f\u202a-\u202e\u2060\ufeff\u00ad]", "", name)).strip()


def norm_name(name: str) -> str:
    """Nome para comparar entre as fontes (acentos, letras gregas, pontuação, maiúsculas, "(card)")."""
    n = re.sub(r"\s*\((card|TCG|OCG)\)$", "", name.strip(), flags=re.I)
    n = "".join(_GREEK.get(ch, ch) for ch in n)
    n = unicodedata.normalize("NFKD", n).encode("ascii", "ignore").decode()
    return re.sub(r"[^0-9a-z]+", "", n.lower())


def base_name(name: str) -> str:
    """Sem a nota final entre parênteses: "Dark Magician (Arkana)" -> "Dark Magician"."""
    return re.sub(r"\s*\([^()]*\)$", "", name.strip())
