# -*- coding: utf-8 -*-
import pathlib
import subprocess
import sys
import tempfile
import unittest

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO_ROOT / "tools"))

from version import extract_changelog_section, resolve_version


def _git(cwd: pathlib.Path, *args: str) -> str:
    return subprocess.check_output(
        ["git", *args],
        cwd=str(cwd),
        text=True,
        encoding="utf-8",
    ).strip()


def _init_repo(root: pathlib.Path, version_code: int = 86, version_name: str = "0.7.38") -> pathlib.Path:
    _git(root, "init", "-b", "master")
    _git(root, "config", "user.email", "test@example.com")
    _git(root, "config", "user.name", "Tester")
    gradle = root / "android" / "app" / "build.gradle.kts"
    gradle.parent.mkdir(parents=True, exist_ok=True)
    gradle.write_text(
        f'android {{\n    defaultConfig {{\n        versionCode = {version_code}\n        versionName = "{version_name}"\n    }}\n}}\n',
        encoding="utf-8",
    )
    _git(root, "add", ".")
    _git(root, "commit", "-m", f"init {version_name}")
    return gradle


class DynamicVersionTest(unittest.TestCase):
    def test_current_repo_matches_git_count_since_0_7_38(self) -> None:
        info = resolve_version(REPO_ROOT)
        expected_count = int(_git(REPO_ROOT, "rev-list", "--count", "b74407d..HEAD"))
        self.assertEqual(info.base_version_name, "0.7.38")
        self.assertEqual(info.commit_count, expected_count)
        self.assertEqual(info.version_name, f"0.7.38.{expected_count}")
        self.assertTrue((info.anchor_commit or "").startswith("b74407d"))

    def test_linear_commits_and_non_version_gradle_edits(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = pathlib.Path(td)
            gradle = _init_repo(root, 86, "0.7.38")
            self.assertEqual(resolve_version(root).version_name, "0.7.38.0")

            (root / "ci.yml").write_text("name: ci\n", encoding="utf-8")
            _git(root, "add", ".")
            _git(root, "commit", "-m", "add ci")
            self.assertEqual(resolve_version(root).version_name, "0.7.38.1")

            gradle.write_text(
                gradle.read_text(encoding="utf-8") + "\n// dynamic version helper\n",
                encoding="utf-8",
            )
            _git(root, "commit", "-am", "touch gradle without version change")
            self.assertEqual(resolve_version(root).version_name, "0.7.38.2")

            gradle.write_text(
                gradle.read_text(encoding="utf-8")
                .replace("versionCode = 86", "versionCode = 87")
                .replace('versionName = "0.7.38"', 'versionName = "0.7.39"'),
                encoding="utf-8",
            )
            _git(root, "commit", "-am", "bump 0.7.39")
            self.assertEqual(resolve_version(root).version_name, "0.7.39.0")

            (root / "fix.txt").write_text("fix\n", encoding="utf-8")
            _git(root, "add", ".")
            _git(root, "commit", "-m", "post-bump fix")
            self.assertEqual(resolve_version(root).version_name, "0.7.39.1")

    def test_upstream_merge_resets_counter_at_merge_commit(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = pathlib.Path(td)
            gradle = _init_repo(root, 86, "0.7.38")

            # Upstream branch gets unrelated commits before bumping to 0.7.39
            _git(root, "checkout", "-b", "upstream")
            (root / "up1.txt").write_text("1\n", encoding="utf-8")
            _git(root, "add", ".")
            _git(root, "commit", "-m", "upstream work 1")
            gradle.write_text(
                'android {\n    defaultConfig {\n        versionCode = 87\n        versionName = "0.7.39"\n    }\n}\n',
                encoding="utf-8",
            )
            _git(root, "commit", "-am", "upstream 0.7.39")

            # Fork branch adds 2 commits on top of 0.7.38
            _git(root, "checkout", "master")
            (root / "fork1.txt").write_text("f1\n", encoding="utf-8")
            _git(root, "add", ".")
            _git(root, "commit", "-m", "fork 1")
            gradle.write_text(
                gradle.read_text(encoding="utf-8") + "\n// fork dynamic resolver\n",
                encoding="utf-8",
            )
            _git(root, "commit", "-am", "fork gradle change")
            self.assertEqual(resolve_version(root).version_name, "0.7.38.2")

            # Merge upstream 0.7.39 cleanly (no conflict with trailing comment)
            _git(root, "merge", "--no-ff", "upstream", "-m", "merge upstream 0.7.39")
            self.assertEqual(resolve_version(root).version_name, "0.7.39.0")

            (root / "fork2.txt").write_text("f2\n", encoding="utf-8")
            _git(root, "add", ".")
            _git(root, "commit", "-m", "fork post-merge")
            self.assertEqual(resolve_version(root).version_name, "0.7.39.1")

    def test_uncommitted_version_bump_starts_at_zero(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = pathlib.Path(td)
            gradle = _init_repo(root, 86, "0.7.38")
            (root / "a.txt").write_text("a\n", encoding="utf-8")
            _git(root, "add", ".")
            _git(root, "commit", "-m", "after 0.7.38")
            self.assertEqual(resolve_version(root).version_name, "0.7.38.1")

            gradle.write_text(
                gradle.read_text(encoding="utf-8").replace('"0.7.38"', '"0.7.40"'),
                encoding="utf-8",
            )
            self.assertEqual(resolve_version(root).version_name, "0.7.40.0")

    def test_non_git_directory_falls_back_to_zero(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = pathlib.Path(td)
            gradle = root / "android" / "app" / "build.gradle.kts"
            gradle.parent.mkdir(parents=True, exist_ok=True)
            gradle.write_text('versionCode = 86\nversionName = "0.7.38"\n', encoding="utf-8")
            info = resolve_version(root)
            self.assertEqual(info.version_name, "0.7.38.0")
            self.assertIsNone(info.anchor_commit)

    def test_changelog_extraction_fallback_and_exact_boundary(self) -> None:
        sample = (
            "# 更新记录\n\n"
            "## 0.7.38（2026-12-09）\n\n"
            "- 修复 0.7.38\n\n"
            "## 0.7.3（2026-11-15）\n\n"
            "- 旧版 0.7.3\n"
        )
        got = extract_changelog_section(sample, "0.7.38.2", "0.7.38")
        self.assertIn("## 0.7.38（2026-12-09）", got)
        self.assertIn("修复 0.7.38", got)
        self.assertNotIn("0.7.3（2026-11-15）", got)

        exact_only = extract_changelog_section(sample, "0.7.3", "0.7.3")
        self.assertTrue(exact_only.startswith("## 0.7.3（2026-11-15）"))

    def test_workflow_checks_out_full_history_and_uses_version_tool(self) -> None:
        wf = (REPO_ROOT / ".github" / "workflows" / "build-release.yml").read_text(
            encoding="utf-8"
        )
        self.assertIn("fetch-depth: 0", wf)
        self.assertIn("resolve_version", wf)
        self.assertIn("output-metadata.json", wf)


if __name__ == "__main__":
    unittest.main()
