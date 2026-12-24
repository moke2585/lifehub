#!/usr/bin/env python3
"""generate_v1_pages.py 的投影规则单测。"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from generate_v1_pages import ProjectionError, generate_v1  # noqa: E402


def v2_page(nodes: list[dict]) -> dict:
    return {
        "schemaVersion": 2,
        "pageId": "game",
        "title": "游戏",
        "nodes": nodes,
    }


class GenerateV1PagesTest(unittest.TestCase):
    def test_motion_board_requires_x_v1_override(self) -> None:
        page = v2_page([{"type": "motionBoard", "sourceId": "board"}])

        with self.assertRaises(ProjectionError) as context:
            generate_v1(page)

        self.assertIn("motionBoard", str(context.exception))
        self.assertIn("x-v1", str(context.exception))

    def test_motion_board_nested_in_when_requires_override(self) -> None:
        page = v2_page(
            [
                {
                    "type": "section",
                    "title": "舞台",
                    "children": [{"type": "motionBoard", "sourceId": "board"}],
                }
            ]
        )

        with self.assertRaises(ProjectionError):
            generate_v1(page)

    def test_x_v1_override_bypasses_motion_board_projection(self) -> None:
        fallback_nodes = [
            {"type": "text", "text": "请升级 LifeHub 以体验动效舞台"},
            {
                "type": "button",
                "label": "打开棋盘",
                "action": {"type": "host", "actionId": "com.example.open"},
            },
        ]
        page = v2_page([{"type": "motionBoard", "sourceId": "board"}])
        page["x-v1"] = {"nodes": fallback_nodes, "topBarActions": []}

        generated = generate_v1(page)

        self.assertEqual(1, generated["schemaVersion"])
        self.assertEqual("game", generated["pageId"])
        self.assertEqual(fallback_nodes, generated["nodes"])
        self.assertEqual([], generated["topBarActions"])
        self.assertNotIn("x-v1", generated)

    def test_other_nodes_still_project(self) -> None:
        page = v2_page(
            [
                {"type": "text", "text": "hello"},
                {"type": "cardList", "sourceId": "cards", "columns": 3},
            ]
        )

        generated = generate_v1(page)

        self.assertEqual(
            [
                {"type": "text", "text": "hello"},
                {"type": "recordList", "sourceId": "cards"},
            ],
            generated["nodes"],
        )


if __name__ == "__main__":
    unittest.main()
