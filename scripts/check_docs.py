# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Roxandi
"""Check the administrator docs from the repository root. See .github/workflows/docs.yml."""

import re
from pathlib import Path
from urllib.parse import unquote, urlsplit

import yaml
from markdown_it import MarkdownIt

readmes = {Path("README.md"), Path("README.ru.md")}
required = {
    "docs/getting-started/installation.md#paper",
    "docs/getting-started/installation.md#velocity",
    "docs/getting-started/compatibility.md",
    "docs/getting-started/staff-rollout.md",
    "docs/administration/commands.md#emergency-access",
    "docs/administration/troubleshooting.md",
    "docs/administration/upgrade.md",
    "docs/README.md",
    "docs/README.md#configure",
    "docs/development/addons.md",
}
markdown = MarkdownIt().enable("table")
errors = []
anchors = {}
links = []


def check_yaml(location, text):
    try:
        list(yaml.safe_load_all(text))
    except yaml.YAMLError as error:
        errors.append(f"{location}: {error}")


pages = readmes | set(Path("docs").rglob("*.md")) | set(Path("examples").rglob("*.md"))
for page in sorted(pages):
    tokens = markdown.parse(page.read_text(encoding="utf-8"))
    anchors[page.resolve()] = set()
    destinations = set()
    for i, token in enumerate(tokens):
        if token.type == "heading_open":
            title = tokens[i + 1].content.lower()
            anchors[page.resolve()].add(re.sub(r"[^\w -]", "", title).replace(" ", "-"))
        elif token.type == "fence":
            start, end = token.map
            location = f"{page}:{start + 1}"
            # CommonMark accepts EOF as an implicit closing fence.
            if end - start != len(token.content.splitlines()) + 2:
                errors.append(f"{location}: unclosed fence")
            if token.info.strip().lower() in {"yaml", "yml"}:
                check_yaml(location, token.content)
        elif token.type == "inline":
            for child in token.children:
                if child.type not in {"link_open", "image"}:
                    continue
                href = child.attrGet("href" if child.type == "link_open" else "src")
                if child.type == "link_open":
                    destinations.add(href)
                url = urlsplit(href)
                if not url.scheme and not url.netloc:
                    target = page.parent / unquote(url.path) if url.path else page
                    links.append((page, href, target.resolve(), unquote(url.fragment)))
    if page in readmes:
        other = "README.ru.md" if page.name == "README.md" else "README.md"
        for missing in sorted((required | {other}) - destinations):
            errors.append(f"{page}: missing navigation link to {missing}")

for page, href, target, fragment in links:
    if not target.exists() or (fragment and target in anchors and fragment not in anchors[target]):
        errors.append(f"{page}: broken link to {href}")

for example in Path("examples").rglob("*"):
    if example.is_file() and example.suffix.lower() in {".yaml", ".yml"}:
        check_yaml(example, example.read_text(encoding="utf-8"))

if errors:
    raise SystemExit("\n".join(errors))
print(f"Checked {len(pages)} pages and {len(links)} relative links.")
