#!/usr/bin/env python3
"""Generates the healthcare and saas sample databases (HSQLDB seed scripts, optionally CSV).

    python3 generate.py                      # writes ../../src/main/resources/data/hsqldb/{healthcare,saas}.script
    python3 generate.py --csv /tmp/samples   # also writes one CSV per table
    python3 generate.py --patients 8000      # bigger healthcare data set

Output is deterministic for a given --seed. Needs only the Python 3 standard library.
"""

import argparse
import os
import random
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import healthcare  # noqa: E402
import saas  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_OUT = os.path.normpath(os.path.join(HERE, "..", "..", "src", "main", "resources", "data", "hsqldb"))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", default=DEFAULT_OUT, help="folder for the .script files")
    ap.add_argument("--csv", help="also write CSV files under this folder (one subfolder per database)")
    ap.add_argument("--seed", type=int, default=20261204)
    ap.add_argument("--patients", type=int, default=3000)
    ap.add_argument("--trials", type=int, default=16000)
    ap.add_argument("--only", choices=["healthcare", "saas"])
    args = ap.parse_args()

    os.makedirs(args.out, exist_ok=True)
    for name, build in [("healthcare", lambda rng: healthcare.build(rng, args.patients)),
                        ("saas", lambda rng: saas.build(rng, args.trials))]:
        if args.only and args.only != name:
            continue
        script = build(random.Random("%s-%d" % (name, args.seed)))
        path = os.path.join(args.out, name + ".script")
        script.write(path)
        print("%s: %s (%.1f MB)" % (name, path, os.path.getsize(path) / 1e6))
        for t in script.tables:
            print("  %-22s %8d rows" % (t.name, len(t.rows)))
        if args.csv:
            script.write_csv(os.path.join(args.csv, name))


if __name__ == "__main__":
    main()
