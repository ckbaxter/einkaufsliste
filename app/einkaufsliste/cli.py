"""Kommandozeile für den Container: Kopplungscode für ein Handy oder Token für Frostock erzeugen."""

from __future__ import annotations

import argparse
import sys

from . import auth, config
from .db import Database


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="einkaufsliste")
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("new-code", help="Kopplungscode für ein Handy erzeugen (gültig 5 Minuten)")
    service = sub.add_parser("new-service-token", help="Token für einen Dienst wie Frostock erzeugen")
    service.add_argument("name", help="Name in der Geräteliste, z. B. Frostock")
    args = parser.parse_args(argv)

    db = Database(config.DATA_DIR / "einkaufsliste.db")
    if args.command == "new-code":
        code = auth.create_pairing_code(db)
        print(f"Kopplungscode: {code['code']} (gültig bis {code['expiresAt']})")
    else:
        name = args.name.strip()
        if not 1 <= len(name) <= 40:
            parser.error("Der Name muss 1 bis 40 Zeichen haben.")
        print(auth.create_service_token(db, name)["token"])
        print("Dieser Token wird nur jetzt angezeigt. Sperren: in der App unter Einstellungen, Geräte.",
              file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
