#!/usr/bin/env python3
"""Render a springdoc OpenAPI JSON document into a readable Chinese Markdown API reference."""

import json
import sys
from pathlib import Path


def resolve_ref(schema, components):
    if not isinstance(schema, dict):
        return {}
    ref = schema.get("$ref")
    if ref:
        name = ref.rsplit("/", 1)[-1]
        return components.get("schemas", {}).get(name, {})
    return schema


def schema_type(schema):
    if not isinstance(schema, dict):
        return "-"
    if "$ref" in schema:
        return schema["$ref"].rsplit("/", 1)[-1]
    if "type" in schema:
        return str(schema["type"])
    if "oneOf" in schema or "anyOf" in schema:
        return "union"
    return "object"


def render(spec):
    info = spec.get("info", {})
    paths = spec.get("paths", {})
    components = spec.get("components", {})
    lines = [
        f"# {info.get('title', '第三方应用接口')}",
        "",
        f"> 版本：{info.get('version', '-')} · 由 OpenAPI 规范自动生成，请勿手工编辑；生成命令见 `scripts/generate-third-party-api-docs.ps1`。",
        "",
    ]
    if info.get("description"):
        lines.extend([info["description"].strip(), ""])

    lines.extend(["## 接口清单", ""])
    for path in sorted(paths):
        item = paths[path]
        for method in ("get", "post", "put", "patch", "delete"):
            op = item.get(method)
            if not isinstance(op, dict):
                continue
            lines.append(f"### {method.upper()} `{path}`")
            lines.append("")
            if op.get("summary"):
                lines.append(f"**{op['summary']}**")
                lines.append("")
            if op.get("description"):
                lines.append(op["description"].strip())
                lines.append("")
            params = op.get("parameters") or []
            if params:
                lines.append("| 参数 | 位置 | 必填 | 说明 |")
                lines.append("|---|---|---|---|")
                for p in params:
                    lines.append(
                        f"| `{p.get('name', '')}` | {p.get('in', '')} | "
                        f"{'是' if p.get('required') else '否'} | "
                        f"{str(p.get('description', '')).replace('|', '／').replace(chr(10), ' ')} |"
                    )
                lines.append("")
            body = op.get("requestBody")
            if body:
                content = body.get("content", {})
                media = ", ".join(content.keys()) if content else "-"
                schema = next(iter(content.values()), {}).get("schema", {})
                lines.append(f"请求体：`{media}` · {schema_type(schema)}")
                lines.append("")
            responses = op.get("responses") or {}
            if responses:
                lines.append("响应：" + "、".join(f"`{code}` {desc.get('description', '')}" for code, desc in sorted(responses.items())))
                lines.append("")

    schemas = components.get("schemas", {})
    if schemas:
        lines.extend(["## 数据模型", ""])
        for name in sorted(schemas):
            schema = schemas[name]
            props = schema.get("properties", {})
            required = set(schema.get("required", []))
            lines.append(f"### {name}")
            lines.append("")
            if schema.get("description"):
                lines.append(schema["description"])
                lines.append("")
            if props:
                lines.append("| 字段 | 类型 | 必填 | 说明 |")
                lines.append("|---|---|---|---|")
                for prop, meta in props.items():
                    lines.append(
                        f"| `{prop}` | {schema_type(meta)} | "
                        f"{'是' if prop in required else '否'} | "
                        f"{str(meta.get('description', '')).replace('|', '／').replace(chr(10), ' ')} |"
                    )
                lines.append("")
    return "\n".join(lines).rstrip() + "\n"


def main():
    if len(sys.argv) != 3:
        print("usage: render_openapi_md.py <openapi.json> <output.md>", file=sys.stderr)
        return 2
    spec = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
    Path(sys.argv[2]).write_text(render(spec), encoding="utf-8")
    print(f"generated {sys.argv[2]}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
