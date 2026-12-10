# -*- coding: utf-8 -*-
"""Resolve the repository's dynamic version from git history and build.gradle.kts.

Base version (`versionName = "x.y.z"` and `versionCode = N`) stays in
`android/app/build.gradle.kts`. The dynamic version format is:

    <base_version_name>.<new_commits_since_base_version_update>

For example, when base version is `0.7.38`, the dynamic version becomes
`0.7.38.<commits>` (counting commits on HEAD since the first-parent commit that
introduced the current `versionName` value in `android/app/build.gradle.kts`).
"""
from __future__ import annotations

import argparse
import json
import os
import pathlib
import re
import subprocess
import sys
from dataclasses import asdict, dataclass

VERSION_CODE_RE = re.compile(r"^\s*versionCode\s*=\s*(\d+)", re.MULTILINE)
VERSION_NAME_RE = re.compile(r'^\s*versionName\s*=\s*"([^\r\n"]+)"', re.MULTILINE)


@dataclass(frozen=True)
class VersionInfo:
    base_version_code: int
    base_version_name: str
    commit_count: int
    version_code: int
    version_name: str
    anchor_commit: str | None = None


def parse_gradle_base_version(gradle_text: str) -> tuple[int, str]:
    code_m = VERSION_CODE_RE.search(gradle_text)
    name_m = VERSION_NAME_RE.search(gradle_text)
    if not code_m or not name_m:
        raise ValueError("Failed to parse versionCode or versionName from build.gradle.kts")
    return int(code_m.group(1)), name_m.group(1)


def _run_git(cwd: pathlib.Path, *args: str) -> str | None:
    env = os.environ.copy()
    env["GIT_TERMINAL_PROMPT"] = "0"
    try:
        proc = subprocess.run(
            ["git", *args],
            cwd=str(cwd),
            env=env,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=10,
        )
    except (OSError, subprocess.SubprocessError):
        return None
    if proc.returncode != 0:
        return None
    return proc.stdout


def resolve_version(repo_root: pathlib.Path | str | None = None) -> VersionInfo:
    root = pathlib.Path(repo_root) if repo_root else pathlib.Path(__file__).resolve().parent.parent
    app_dir = root / "android" / "app"
    gradle_file = app_dir / "build.gradle.kts"
    gradle_text = gradle_file.read_text(encoding="utf-8")
    base_code, base_name = parse_gradle_base_version(gradle_text)

    commits_out = _run_git(
        app_dir, "log", "--first-parent", "--format=%H", "--", gradle_file.name
    )
    anchor: str | None = None
    if commits_out:
        for commit in (ln.strip() for ln in commits_out.splitlines()):
            if not commit:
                continue
            hist_text = _run_git(app_dir, "show", f"{commit}:./{gradle_file.name}")
            if hist_text is None:
                break
            m = VERSION_NAME_RE.search(hist_text)
            if m and m.group(1) == base_name:
                anchor = commit
            else:
                break

    commit_count = 0
    if anchor:
        count_out = _run_git(app_dir, "rev-list", "--count", f"{anchor}..HEAD")
        if count_out is not None:
            try:
                commit_count = max(0, int(count_out.strip()))
            except ValueError:
                commit_count = 0

    return VersionInfo(
        base_version_code=base_code,
        base_version_name=base_name,
        commit_count=commit_count,
        version_code=base_code,
        version_name=f"{base_name}.{commit_count}",
        anchor_commit=anchor,
    )


def extract_changelog_section(
    changelog_text: str,
    version_name: str,
    base_version_name: str | None = None,
    max_chars: int | None = None,
) -> str:
    """Return the matching `## <version>` section from CHANGELOG.md, falling back to base_version_name."""
    candidates = [version_name]
    if base_version_name and base_version_name != version_name:
        candidates.append(base_version_name)

    lines = changelog_text.splitlines()
    for target in candidates:
        heading_re = re.compile(rf"^##\s+v?{re.escape(target)}(?:$|\D)")
        notes: list[str] = []
        in_section = False
        for line in lines:
            if line.startswith("## "):
                if in_section:
                    break
                in_section = bool(heading_re.match(line))
            if in_section:
                notes.append(line)
        text = "\n".join(notes).strip()
        if text:
            return text[:max_chars] if max_chars else text
    return ""


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Resolve dynamic repository version")
    parser.add_argument("--repo-root", default=None, help="Repository root directory")
    parser.add_argument("--json", action="store_true", help="Output JSON metadata")
    args = parser.parse_args(argv)

    info = resolve_version(args.repo_root)
    if args.json:
        print(json.dumps(asdict(info), ensure_ascii=False))
    else:
        print(info.version_name)
    return 0


if __name__ == "__main__":
    sys.exit(main())
