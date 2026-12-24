#!/usr/bin/env python3
"""从 pages-v2/ 生成旧宿主使用的 pages/。

约定：
- pages-v2/ 是双轨页面的唯一源文件。
- 无法直接投影到 v1 的页面，在 v2 JSON 中提供 "x-v1" 覆盖块：
  {"x-v1": {"nodes": [...], "topBarActions": [...]?}}
- 生成器只做结构性投影；遇到 when/tabs/banner/switch/slider/keyValue/progress/motionBoard
  这类无法无损投影的节点时要求显式覆盖，避免静默改变旧宿主行为。

用法：
  python tools/generate_v1_pages.py          # 生成 pages/
  python tools/generate_v1_pages.py --check  # CI 校验生成结果是否与仓库一致
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any


class ProjectionError(Exception):
    pass


def project_nodes(nodes: list[dict[str, Any]]) -> list[dict[str, Any]]:
    out: list[dict[str, Any]] = []
    for node in nodes:
        out.extend(project_node(node))
    return out


def project_node(node: dict[str, Any]) -> list[dict[str, Any]]:
    node_type = node.get("type")
    if node_type == "pane":
        return project_nodes(
            list(node.get("primary") or []) + list(node.get("secondary") or [])
        )
    if node_type == "cardList":
        if "loadMoreAction" in node or "loadMoreLabel" in node:
            raise ProjectionError("cardList.loadMoreAction 无法投影到 v1，请提供 x-v1")
        projected: dict[str, Any] = {"type": "recordList"}
        for key in (
            "sourceId",
            "emptyTitle",
            "emptyMessage",
            "emptyActionLabel",
            "emptyAction",
            "carryInputs",
            "collapsedCount",
        ):
            if key in node:
                projected[key] = node[key]
        return [projected]
    if node_type == "divider":
        return []
    if node_type in {
        "when",
        "tabs",
        "banner",
        "switch",
        "slider",
        "keyValue",
        "progress",
        "motionBoard",
    }:
        raise ProjectionError(f"{node_type} 无法无损投影到 v1，请提供 x-v1")

    projected = dict(node)
    projected.pop("validation", None)
    projected.pop("loadMoreAction", None)
    projected.pop("loadMoreLabel", None)
    for key in ("children", "nodes", "primary", "secondary"):
        if key in projected:
            projected[key] = project_nodes(list(projected[key]))
    return [projected]


def generate_v1(v2: dict[str, Any]) -> dict[str, Any]:
    page_id = v2.get("pageId")
    if not page_id:
        raise ProjectionError("缺少 pageId")

    override = v2.get("x-v1")
    if override is not None:
        if not isinstance(override, dict):
            raise ProjectionError("x-v1 必须是对象")
        nodes = override.get("nodes")
        if not isinstance(nodes, list):
            raise ProjectionError("x-v1.nodes 必须是数组")
        result: dict[str, Any] = {
            "schemaVersion": 1,
            "pageId": page_id,
            "title": override.get("title", v2.get("title", "")),
        }
        top_bar = override.get("topBarActions", v2.get("topBarActions"))
        if top_bar is not None:
            result["topBarActions"] = top_bar
        result["nodes"] = nodes
        return result

    result = {
        "schemaVersion": 1,
        "pageId": page_id,
        "title": v2.get("title", ""),
    }
    if "topBarActions" in v2:
        result["topBarActions"] = v2["topBarActions"]
    result["nodes"] = project_nodes(list(v2.get("nodes") or []))
    return result


def plugin_roots(host_root: Path) -> list[Path]:
    roots: list[Path] = []
    for repo in sorted(host_root.parent.glob("lifehub-plugin-*")):
        assets = repo / "src/main/assets/plugins"
        if not assets.is_dir():
            continue
        for plugin_dir in sorted(assets.iterdir()):
            if (plugin_dir / "pages-v2").is_dir():
                roots.append(plugin_dir)
    return roots


def render(document: dict[str, Any]) -> str:
    return json.dumps(document, ensure_ascii=False, indent=2) + "\n"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="只校验，不写入")
    args = parser.parse_args()

    host_root = Path(__file__).resolve().parents[1]
    roots = plugin_roots(host_root)
    if not roots:
        print("未找到包含 pages-v2 的插件目录", file=sys.stderr)
        return 1

    failures: list[str] = []
    for root in roots:
        pages_v2 = root / "pages-v2"
        pages_v1 = root / "pages"
        for source in sorted(pages_v2.glob("*.json")):
            target = pages_v1 / source.name
            try:
                v2 = json.loads(source.read_text(encoding="utf-8"))
                generated = generate_v1(v2)
            except (ProjectionError, json.JSONDecodeError) as error:
                failures.append(f"{source}: {error}")
                continue

            if args.check:
                if not target.exists():
                    failures.append(f"{target}: 缺少生成的 v1 页面")
                    continue
                current = json.loads(target.read_text(encoding="utf-8"))
                if current != generated:
                    failures.append(
                        f"{target}: 与 pages-v2/{source.name} 生成结果不一致，"
                        "请运行 python tools/generate_v1_pages.py"
                    )
            else:
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_text(render(generated), encoding="utf-8")

    if failures:
        for failure in failures:
            print(failure, file=sys.stderr)
        return 1
    print(f"v1 pages {'checked' if args.check else 'generated'}: {len(roots)} plugin(s)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
