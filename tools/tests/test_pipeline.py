"""Unit tests for the offline pack classification/normalization helpers."""
from __future__ import annotations

import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))

import build_pack  # noqa: E402


class ClassificationTest(unittest.TestCase):
    def test_black_fill_is_tintable_outline_fill(self) -> None:
        groups = [{
            "d": "M0,0 L10,0 L10,10 Z",
            "fill": "#000000",
            "fill_rule": "evenodd",
            "stroke": None,
            "stroke_width": 0.0,
        }]
        klass, tintable, white = build_pack.classify(groups)
        self.assertEqual("outline-fill", klass)
        self.assertTrue(tintable)
        self.assertFalse(white)

    def test_stroke_only_art_is_stroke(self) -> None:
        groups = [{
            "d": "M0,0 L10,10",
            "fill": None,
            "fill_rule": "nonzero",
            "stroke": "#000000",
            "stroke_width": 4.0,
        }]
        klass, tintable, white = build_pack.classify(groups)
        self.assertEqual("stroke", klass)
        self.assertTrue(tintable)
        self.assertFalse(white)

    def test_multi_colour_art_is_color(self) -> None:
        groups = [{
            "d": "M0,0 L10,0 L10,10 Z",
            "fill": "#25a8e0",
            "fill_rule": "nonzero",
            "stroke": None,
            "stroke_width": 0.0,
        }]
        klass, tintable, _ = build_pack.classify(groups)
        self.assertEqual("color", klass)
        self.assertFalse(tintable)

    def test_black_and_white_is_not_tintable(self) -> None:
        groups = [
            {"d": "M0,0L10,0L10,10Z", "fill": "#000000", "fill_rule": "evenodd",
             "stroke": None, "stroke_width": 0.0},
            {"d": "M2,2L8,2L8,8Z", "fill": "#ffffff", "fill_rule": "evenodd",
             "stroke": None, "stroke_width": 0.0},
        ]
        klass, tintable, white = build_pack.classify(groups)
        self.assertEqual("outline-fill", klass)
        self.assertFalse(tintable)
        self.assertTrue(white)

    def test_polyline_length_and_path(self) -> None:
        d, length = build_pack.polyline_d([[(0, 0), (0, 10), (0, 20)]])
        self.assertIn("M 0", d)
        self.assertAlmostEqual(20.0, length, places=3)


if __name__ == "__main__":
    unittest.main()
