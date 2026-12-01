"""CASI Direct - product pictures for casidirectProductCatalog (22), in the CASI Shop's style.

Reuses 10_product_images.py: its palette, formats, ontology graph, helping hands, caption and upload/re-index
Groovy. Only the products, the catalog and the index differ, plus two new drawings (the handbook and the online
course). `casi run` (step dimages) loads this module like 10: write_all(), PRODUCTS, UPLOAD, REINDEX, CATALOG, INDEX.

usage:
  python 23_casidirect_images.py      # write images/casidirect-*.svg only
"""
from __future__ import annotations

import importlib.util
from pathlib import Path

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("casi_product_images_base", HERE / "10_product_images.py")
base = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(base)

CATALOG = "casidirectProductCatalog"
INDEX = "casidirectIndex"
OUT = base.OUT
FORMATS = base.FORMATS
UPLOAD = base.UPLOAD
REINDEX = base.REINDEX
INK, PETROL, PETROL_DEEP, AMBER, MIST, PAPER, WHITE, FONT = (
    base.INK, base.PETROL, base.PETROL_DEEP, base.AMBER, base.MIST, base.PAPER, base.WHITE, base.FONT)


def _small_graph(cx: int, cy: int, scale: float) -> str:
    """The ontology glyph, scaled around a point (for the book cover and the course screen)."""
    hx, hy = base.HUB
    return (f'<g transform="translate({cx} {cy}) scale({scale}) translate({-hx} {-hy})">'
            f'{base.ontology_glyph("M")}</g>')


def starter(fmt: str) -> str:
    return base.ontology(fmt, "Starter Kit", "Personal Ontology Starter Kit · guide, cards and USB media")


def bundle(fmt: str) -> str:
    """The starter kit's picture with the plan's "1 YEAR" badge."""
    tier = FORMATS[fmt]
    text = base.ontology(fmt, "Starter Kit + Plan", "Starter Kit with a 1-year Personal Update Plan")
    return text.replace("</svg>", base.badge(tier) + "</svg>") if tier in ("L", "M") else text


def book(fmt: str) -> str:
    tier = FORMATS[fmt]
    defs, body = base.background(tier, MIST, PAPER, dots=False)
    sw = {"L": 10, "M": 12, "S": 20, "XS": 30}[tier]
    # a paperback, slightly turned: spine, cover with the graph, a bookmark ribbon
    cover = (f'<rect x="330" y="150" width="560" height="760" rx="18" fill="{PETROL}" stroke="{INK}" stroke-width="{sw}"/>'
             f'<rect x="300" y="160" width="60" height="740" rx="12" fill="{PETROL_DEEP}" stroke="{INK}" stroke-width="{sw}"/>')
    if tier != "XS":
        cover += f'<rect x="420" y="250" width="380" height="380" rx="190" fill="{WHITE}" opacity="0.9"/>'
        cover += _small_graph(610, 440, 0.42)
        cover += f'<path d="M780 150 v170 l30 -26 l30 26 v-170 z" fill="{AMBER}" stroke="{INK}" stroke-width="{sw * 0.6:.0f}"/>'
    else:
        cover += f'<circle cx="610" cy="470" r="150" fill="{AMBER}" stroke="{INK}" stroke-width="{sw}"/>'
    if tier == "L":
        cover += (f'<text x="610" y="735" text-anchor="middle" font-family="{FONT}" font-size="54" font-weight="700" '
                  f'fill="{WHITE}">Ontologies</text>'
                  f'<text x="610" y="800" text-anchor="middle" font-family="{FONT}" font-size="54" font-weight="700" '
                  f'fill="{WHITE}">Explained</text>')
    body += f'<g transform="rotate(-6 600 530)">{cover}</g>'
    body += base.caption(tier, "Ontologies Explained", "The handbook · 240 pages, paperback")
    return base.svg(fmt, "Ontologies Explained", body, defs)


def course(fmt: str) -> str:
    tier = FORMATS[fmt]
    defs, body = base.background(tier, "#d5e6ea", PAPER, dots=False)
    sw = {"L": 10, "M": 12, "S": 20, "XS": 30}[tier]
    # a laptop: screen with the graph and a play button, keyboard deck below
    body += (f'<rect x="230" y="210" width="740" height="480" rx="26" fill="{INK}" stroke="{INK}" stroke-width="{sw}"/>'
             f'<rect x="262" y="242" width="676" height="416" rx="10" fill="{WHITE}"/>'
             f'<path d="M140 720 h920 l-60 90 h-800 z" fill="{PETROL}" stroke="{INK}" stroke-width="{sw}" stroke-linejoin="round"/>')
    if tier != "XS":
        body += _small_graph(600, 450, 0.4)
    body += (f'<circle cx="600" cy="450" r="{90 if tier != "XS" else 150}" fill="{AMBER}" stroke="{INK}" stroke-width="{sw}" opacity="0.95"/>'
             f'<path d="M{575 if tier != "XS" else 555} {410 if tier != "XS" else 385} l{70 if tier != "XS" else 105} 40 '
             f'l-{70 if tier != "XS" else 105} 40 z" transform="{"" if tier != "XS" else "translate(0 25)"}" fill="{INK}"/>')
    body += base.caption(tier, "Ontology Basics", "Online course · 24 lessons, 12 months' access")
    return base.svg(fmt, "Ontology Basics", body, defs)


def update_plan(fmt: str) -> str:
    return base.helping_hands(fmt, "Update Plan", "1-year personal plan · new templates and e-mail help")


PRODUCTS = {  # product code -> (file stem, picture name, drawing)
    "CASI-D-STARTER": ("casidirect-starter-kit", "CASI Direct Starter Kit", starter),
    "CASI-D-BOOK": ("casidirect-handbook", "Ontologies Explained", book),
    "CASI-D-BUNDLE": ("casidirect-starter-kit-plan", "CASI Direct Starter Kit and Plan", bundle),
    "CASI-D-COURSE": ("casidirect-course", "Ontology Basics Online Course", course),
    "CASI-D-PLAN": ("casidirect-update-plan", "CASI Direct Update Plan", update_plan),
}


def write_all() -> dict[str, dict[str, str]]:
    OUT.mkdir(exist_ok=True)
    files: dict[str, dict[str, str]] = {}
    for code, (stem, _, draw) in PRODUCTS.items():
        files[code] = {}
        for fmt in FORMATS:
            text = draw(fmt)
            (OUT / f"{stem}-{fmt}.svg").write_text(text, encoding="utf-8")
            files[code][fmt] = text
    return files


if __name__ == "__main__":
    for code, by_fmt in write_all().items():
        print(code, len(by_fmt), "files")
