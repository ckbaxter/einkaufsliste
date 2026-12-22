"""Namen vergleichen und zu einem Artikel eine Kategorie vorschlagen.

Die Android-App rechnet genauso (domain/Names.kt), damit Vorschläge auch offline stimmen. Beide Seiten prüfen
dieselben Beispiele aus tests/suggestion_cases.json.
"""

from __future__ import annotations

import re
import unicodedata
from typing import Iterable

MIN_PART_LENGTH = 4  # kürzere Stichwörter (z. B. „ei“, „eis“) zählen nur als ganzes Wort
_WORD = re.compile(r"[^\W\d_]+")


def clean(name: str) -> str:
    return " ".join(unicodedata.normalize("NFC", name).split())


def name_key(name: str) -> str:
    """Schlüssel für „derselbe Artikel“: ohne Groß-/Kleinschreibung und doppelte Leerzeichen."""
    return clean(name).lower()


def _score(key: str, words: list[str], keyword: str) -> tuple[int, int]:
    """Wie gut ein Stichwort passt: ganzes Wort vor Wortende vor Wortanfang, danach das längere Stichwort.

    Das Wortende zählt mehr, weil es im Deutschen die Sache nennt: Apfelsaft ist ein Saft, kein Apfel.
    """
    if key == keyword or keyword in words:
        return 3, len(keyword)
    if len(keyword) >= MIN_PART_LENGTH:
        if any(w.endswith(keyword) for w in words):
            return 2, len(keyword)
        if any(w.startswith(keyword) for w in words):
            return 1, len(keyword)
    return 0, 0


def suggest(name: str, categories: Iterable[tuple[str, list[str]]]) -> str | None:
    """Kategorie-ID mit dem am besten passenden Stichwort oder None. Eingabe: (ID, Stichwörter) je Kategorie."""
    key = name_key(name)
    words = _WORD.findall(key)
    best, best_id = (0, 0), None
    for cat_id, keywords in categories:
        for keyword in keywords:
            score = _score(key, words, keyword)
            if score > best:
                best, best_id = score, cat_id
    return best_id
