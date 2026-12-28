#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Generates the healthcare, saas and retail sample databases (HSQLDB seed scripts, optionally CSV).

    python3 generate.py                      # writes each seed into its samples package (CWBA-1122):
                                             # pentaho-samples/src/main/packages/<package>/database/<name>.script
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
import retail  # noqa: E402
import saas  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
RETAIL_MAX_BYTES = 6 * 1000 * 1000   # CWBA-525: the third sample subject stays small
# CWBA-1122: each seed is in the samples package that serves its database
PACKAGES = os.path.normpath(os.path.join(HERE, "..", "..", "..", "pentaho-samples", "src", "main", "packages"))
PACKAGE_OF = {"healthcare": "samples-meridian-health", "saas": "samples-flowboard-saas", "retail": "samples-retail"}


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", help="one folder for all the .script files (default: each in its samples package)")
    ap.add_argument("--csv", help="also write CSV files under this folder (one subfolder per database)")
    ap.add_argument("--seed", type=int, default=20261204)
    ap.add_argument("--patients", type=int, default=3000)
    ap.add_argument("--trials", type=int, default=16000)
    ap.add_argument("--orders", type=int, default=9000, help="retail orders (the retail script must stay under 6 MB)")
    ap.add_argument("--only", choices=["healthcare", "saas", "retail"])
    args = ap.parse_args()

    for name, build in [("healthcare", lambda rng: healthcare.build(rng, args.patients)),
                        ("saas", lambda rng: saas.build(rng, args.trials)),
                        ("retail", lambda rng: retail.build(rng, args.orders))]:
        if args.only and args.only != name:
            continue
        script = build(random.Random("%s-%d" % (name, args.seed)))
        out = args.out or os.path.join(PACKAGES, PACKAGE_OF[name], "database")
        os.makedirs(out, exist_ok=True)
        path = os.path.join(out, name + ".script")
        script.write(path)
        print("%s: %s (%.1f MB)" % (name, path, os.path.getsize(path) / 1e6))
        if name == "retail" and os.path.getsize(path) > RETAIL_MAX_BYTES:
            sys.exit("retail: %d bytes, over the %d byte cap (CWBA-525); make it smaller" % (os.path.getsize(path), RETAIL_MAX_BYTES))
        for t in script.tables:
            print("  %-22s %8d rows" % (t.name, len(t.rows)))
        if args.csv:
            script.write_csv(os.path.join(args.csv, name))


if __name__ == "__main__":
    main()
