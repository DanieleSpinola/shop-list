"""Merging free-text quantities, used when a preset item already exists on a list.

Rules (see docs/spec.md §6):
- both sides parse as ``<number> [unit]`` with the same unit (case-insensitive) → numbers summed
- one side empty → the other side is kept
- otherwise → ``"<a> + <b>"``
"""

import re
from decimal import Decimal, InvalidOperation

_QTY_RE = re.compile(r"^\s*(?P<num>\d+(?:[.,]\d+)?)\s*(?P<unit>[^\d\s].*?)?\s*$")


def _parse(value: str) -> tuple[Decimal, str] | None:
    match = _QTY_RE.match(value)
    if not match:
        return None
    try:
        number = Decimal(match.group("num").replace(",", "."))
    except InvalidOperation:  # pragma: no cover - regex already guarantees a valid number
        return None
    return number, (match.group("unit") or "").strip()


def _format(number: Decimal) -> str:
    text = format(number.normalize(), "f")
    return text.rstrip("0").rstrip(".") if "." in text else text


def merge_quantities(existing: str | None, added: str | None) -> str | None:
    existing = (existing or "").strip()
    added = (added or "").strip()
    if not existing:
        return added or None
    if not added:
        return existing

    a, b = _parse(existing), _parse(added)
    if a and b and a[1].lower() == b[1].lower():
        total = _format(a[0] + b[0])
        return f"{total} {a[1]}".strip()
    return f"{existing} + {added}"


def merge_notes(existing: str | None, added: str | None) -> str | None:
    existing = (existing or "").strip()
    added = (added or "").strip()
    if not added or added.lower() in existing.lower():
        return existing or None
    if not existing:
        return added
    return f"{existing}; {added}"
