"""Eingaben der API. JSON nutzt camelCase, im Code snake_case. Unbekannte Felder werden abgelehnt."""

from __future__ import annotations

import datetime as dt
import unicodedata
from typing import Annotated

from pydantic import AfterValidator, BaseModel, ConfigDict, Field, StringConstraints
from pydantic.alias_generators import to_camel


def _no_control_characters(value: str) -> str:
    if any(unicodedata.category(c) == "Cc" for c in value):
        raise ValueError("Steuerzeichen sind nicht erlaubt")
    return value


def _offer(value: str) -> str:
    """„open“, der Montag der Angebotswoche oder leer (kein Angebot)."""
    if value in ("", "open"):
        return value
    try:
        day = dt.date.fromisoformat(value)
    except ValueError:
        day = None
    if day is None or day.isoformat() != value or day.weekday() != 0:
        raise ValueError("Ein Angebot ist „open“ oder der Montag einer Woche")
    return value


def _text(max_length: int, min_length: int = 1):
    return Annotated[str, StringConstraints(strip_whitespace=True, min_length=min_length, max_length=max_length),
                     AfterValidator(_no_control_characters)]


Name40 = _text(40)
Name80 = _text(80)
Quantity = _text(20, min_length=0)
Note = _text(200, min_length=0)
Offer = Annotated[str, StringConstraints(max_length=10), AfterValidator(_offer)]
Icon = _text(16)
Color = Annotated[str, StringConstraints(pattern=r"^#[0-9A-Fa-f]{6}$")]
Code6 = Annotated[str, StringConstraints(pattern=r"^[0-9]{6}$")]
Version = Annotated[int, Field(ge=1, le=2**31 - 1)]
SortOrder = Annotated[int, Field(ge=-1_000_000, le=1_000_000)]
Id = Annotated[str, StringConstraints(pattern=r"^[A-Za-z0-9-]{1,64}$")]
Uuid = Annotated[str, StringConstraints(
    pattern=r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")]


class Base(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True, extra="forbid")


class PairIn(Base):
    code: Code6
    name: Name40


class StoreIn(Base):
    name: Name40
    color: Color
    sort_order: SortOrder = 0


class StorePatch(Base):
    version: Version
    name: Name40 | None = None
    color: Color | None = None
    sort_order: SortOrder | None = None
    category_order: list[Id] | None = Field(default=None, max_length=200)


class LogoIn(Base):
    website: _text(200)


class CategoryIn(Base):
    name: Name40
    icon: Icon
    color: Color
    parent_id: Id | None = None
    sort_order: SortOrder = 0


class CategoryPatch(Base):
    version: Version
    name: Name40 | None = None
    icon: Icon | None = None
    color: Color | None = None
    sort_order: SortOrder | None = None


class ItemIn(Base):
    id: Uuid | None = None
    store_id: Id
    name: Name80
    quantity: Quantity | None = None
    note: Note | None = None
    offer: Offer | None = None
    category_id: Id | None = None


class ItemPatch(Base):
    version: Version
    name: Name80 | None = None
    quantity: Quantity | None = None
    note: Note | None = None
    offer: Offer | None = None
    category_id: Id | None = None


class DoneIn(Base):
    version: Version
    done: bool
