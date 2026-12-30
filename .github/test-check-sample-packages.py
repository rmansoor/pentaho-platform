#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""CWBA-1343: check-sample-packages.py refuses a package whose 1.0 pipeline changed, and accepts the 1.0 version and a
pipeline 1.0 never had. Run: python3 .github/test-check-sample-packages.py"""
import importlib.util
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("checker", Path(__file__).with_name("check-sample-packages.py"))
checker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checker)

RETAIL = "/public/Retail/Pipelines/Monthly Sales by Channel.ktr"


class PipelineGuard(unittest.TestCase):
    def piece(self, path, sha):
        return {"group": "pipelines", "kind": "file", "path": path, "sha256": sha}

    def test_the_1_0_version_passes(self):
        (sha,) = checker.PIPELINES_1_0[RETAIL]
        self.assertEqual([], checker.pipeline_problems("samples-retail", [self.piece(RETAIL, sha)]))

    def test_a_changed_1_0_pipeline_fails_and_names_the_story(self):
        problems = checker.pipeline_problems("samples-retail", [self.piece(RETAIL, "0" * 64)])
        self.assertEqual(1, len(problems))
        self.assertIn(RETAIL, problems[0])
        self.assertIn("CWBA-1343", problems[0])

    def test_a_pipeline_1_0_never_had_and_other_files_pass(self):
        pieces = [self.piece("/public/Retail/Pipelines/New.ktr", "1" * 64),
                  {"group": "reports", "kind": "file", "path": "/public/Retail/Reports/Order Sheet.prpt", "sha256": "2" * 64}]
        self.assertEqual([], checker.pipeline_problems("samples-retail", pieces))

    def test_the_frozen_list_matches_the_samples_today(self):
        for path, shas in checker.PIPELINES_1_0.items():
            data = (checker.SAMPLES / path.lstrip("/")).read_bytes()
            self.assertIn(checker.sha(data), shas, path)


if __name__ == "__main__":
    unittest.main()
