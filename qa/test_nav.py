"""Offline self-tests for the Search-grid navigation model in qa/app_flow.py.

These run WITHOUT a TV: they feed synthetic uiautomator XML that reproduces the cases that broke
blind navigation (two-column grid, same title twice with different years, focus on a card
container). Any change to result_rows / grid_positions / card_index_at must keep these green, and
qa/sweep.py runs them before touching the device.

    python qa/test_nav.py
"""
from __future__ import annotations

import unittest

import app_flow as af


def node(text: str, x1: int, y1: int, x2: int, y2: int, focused: bool = False) -> str:
    f = ' focused="true"' if focused else ""
    return f'<node class="android.widget.TextView" text="{text}" bounds="[{x1},{y1}][{x2},{y2}]"{f} />'


def card(x: int, y: int, title: str, year: int, focused: bool = False) -> str:
    """A two-column search card: title line above its year/rating meta line."""
    return (
        node(title, x, y, x + 320, y + 40, focused)
        + node(f"{year} · ★ 7.0", x, y + 42, x + 220, y + 78)
    )


def screen(cards: str) -> str:
    return (
        '<?xml version="1.0" encoding="UTF-8"?><hierarchy rotation="0">'
        '<node class="android.widget.FrameLayout" text="" bounds="[0,0][1920,1080]">'
        + cards
        + "</node></hierarchy>"
    )


class GridModelTest(unittest.TestCase):
    def test_two_columns_are_ordered_by_row_then_column(self):
        xml = screen(card(180, 300, "The Gallerist", 2026) + card(760, 300, "The Gallerist", 2021))
        rows = af.result_rows(xml)
        self.assertEqual(
            [("The Gallerist", 2026, 180, 300), ("The Gallerist", 2021, 760, 300)],
            rows,
        )
        self.assertEqual([(0, 0), (0, 1)], af.grid_positions(rows))

    def test_same_title_twins_are_distinguished_by_year_and_position(self):
        xml = screen(
            card(180, 300, "The Gallerist", 2026)
            + card(760, 300, "The Gallerist", 2021)
            + card(180, 400, "Wildwood", 2024)
        )
        rows = af.result_rows(xml)
        self.assertEqual([2026, 2021, 2024], [r[1] for r in rows])
        positions = af.grid_positions(rows)
        self.assertEqual([(0, 0), (0, 1), (1, 0)], positions)

    def test_focus_on_container_resolves_to_the_right_card(self):
        # Focusable card container (no text) around the SECOND card only.
        focused_container = '<node class="android.widget.FrameLayout" text="" bounds="[740,280][1180,420]" focused="true" />'
        xml = screen(card(180, 300, "The Gallerist", 2026) + card(760, 300, "The Gallerist", 2021) + focused_container)
        rows = af.result_rows(xml)
        self.assertEqual(1, af.card_index_at(xml, rows))

    def test_no_focus_returns_none(self):
        xml = screen(card(180, 300, "The Gallerist", 2026))
        rows = af.result_rows(xml)
        self.assertIsNone(af.card_index_at(xml, rows))

    def test_side_menu_labels_are_not_cards(self):
        xml = screen(
            node("Top rated", 1500, 300, 1700, 340)
            + node("2019 · ★ 7.5", 1500, 342, 1700, 378)
            + card(180, 300, "Wildwood", 2024)
        )
        rows = af.result_rows(xml)
        self.assertEqual([("Wildwood", 2024, 180, 300)], rows)


if __name__ == "__main__":
    unittest.main(verbosity=2)
