"""The language-policy gate must be able to fail, and on exactly the drift it was written for.

The cases stage a synthetic tree because the gate's three checks (locale
directories, Kotlin literals, Swift locale branching) are pure tree patterns:
each test builds the smallest tree that exercises one, mutates it, and asserts
the finding names the defect. The pass cases are pinned too -- `values-night`
is not a locale, a `+N` counter and an animation label are not copy, previews
and tests are out of scope, and the shell modules' val-assigned chrome labels
are the documented limit. The anchor case asserts the real repository is clean,
so a mutation that stops matching cannot report a green it did not earn.
"""

import importlib.util
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-language-policy.py")
SPEC = importlib.util.spec_from_file_location("verify_language_policy", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def write(self, rel: str, text: str) -> None:
        path = self.root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def errors(self) -> list[str]:
        return guard.findings(self.root)


CLEAN_KOTLIN = "core/ui/src/commonMain/kotlin/com/example/demo/Demo.kt"


class TestLocaleDirectories(Fixture):
    def test_values_tr_fails(self) -> None:
        self.write("shared/src/commonMain/composeResources/values-tr/strings.xml", "<resources/>\n")
        self.assertTrue(any("locale resource directory" in e for e in self.errors()), self.errors())

    def test_values_en_fails_too(self) -> None:
        # English lives in plain values/; values-en is still a locale directory.
        self.write("androidApp/src/main/res/values-en/strings.xml", "<resources/>\n")
        self.assertTrue(any("locale resource directory" in e for e in self.errors()), self.errors())

    def test_values_night_is_not_a_locale(self) -> None:
        self.write("androidApp/src/main/res/values-night/themes.xml", "<resources/>\n")
        self.write("androidApp/src/main/res/values/strings.xml", "<resources/>\n")
        self.assertEqual(self.errors(), [], self.errors())


class TestKotlinLiterals(Fixture):
    def test_clean_tree_passes(self) -> None:
        self.write(
            CLEAN_KOTLIN,
            "fun demo() { Text(stringResource(Res.string.demo_title)) }\n",
        )
        self.assertEqual(self.errors(), [], self.errors())

    def test_text_literal_fails(self) -> None:
        self.write(CLEAN_KOTLIN, 'fun demo() { Text("Delete everything") }\n')
        self.assertTrue(any("Text() literal" in e for e in self.errors()), self.errors())

    def test_symbol_and_counter_are_not_copy(self) -> None:
        self.write(
            CLEAN_KOTLIN,
            'fun demo(n: Int) { Text("✦"); Text("+${n - 3}") }\n',
        )
        self.assertEqual(self.errors(), [], self.errors())

    def test_content_description_literal_fails(self) -> None:
        self.write(
            CLEAN_KOTLIN,
            'fun demo() { Icon(modifier = Modifier.semantics { contentDescription = "Close dialog" }) }\n',
        )
        self.assertTrue(
            any("contentDescription literal" in e for e in self.errors()), self.errors()
        )

    def test_named_copy_fails_but_animation_label_passes(self) -> None:
        self.write(CLEAN_KOTLIN, 'fun demo() { Dialog(title = "Delete everything") }\n')
        self.assertTrue(any("hardcoded title copy" in e for e in self.errors()), self.errors())
        self.write(CLEAN_KOTLIN, 'fun demo() { animate(label = "requirementColor") }\n')
        self.assertEqual(self.errors(), [], self.errors())

    def test_val_assigned_copy_in_ui_module_fails(self) -> None:
        self.write(
            "shared/src/commonMain/kotlin/com/example/demo/Share.kt",
            'val label = "Drop to share with MetoChat"\n',
        )
        self.assertTrue(any("val-assigned UI copy" in e for e in self.errors()), self.errors())

    def test_val_assigned_copy_in_shell_module_is_out_of_scope(self) -> None:
        # Documented limit: desktop/android shell chrome keeps English literals.
        self.write(
            "desktopApp/src/main/kotlin/com/example/demo/Main.kt",
            'val label = "Drop to share with MetoChat"\n',
        )
        self.assertEqual(self.errors(), [], self.errors())

    def test_previews_and_tests_are_excluded(self) -> None:
        self.write(
            "core/ui/src/commonMain/kotlin/com/example/demo/DemoPreviews.kt",
            'fun demo() { Text("Delete this chat?") }\n',
        )
        self.write(
            "core/ui/src/commonTest/kotlin/com/example/demo/DemoTest.kt",
            'fun demo() { Text("Delete this chat?") }\n',
        )
        self.assertEqual(self.errors(), [], self.errors())

    def test_kotlin_locale_branch_fails(self) -> None:
        self.write(
            "desktopApp/src/main/kotlin/com/example/demo/Main.kt",
            'val label = if (Locale.getDefault().language == "tr") "Bırak" else "Drop"\n',
        )
        self.assertTrue(any("locale-conditional" in e for e in self.errors()), self.errors())


class TestSwift(Fixture):
    def test_english_literal_passes(self) -> None:
        self.write("iosApp/WidgetExtension/Widgets.swift", 'Text("Chats")\n')
        self.assertEqual(self.errors(), [], self.errors())

    def test_locale_ternary_fails(self) -> None:
        self.write(
            "iosApp/ShareExtension/Share.swift",
            'Text(tr ? "İçerik" : "Done")\n'
            'private var tr: Bool { Locale.current.language.languageCode?.identifier == "tr" }\n',
        )
        found = self.errors()
        self.assertTrue(any("locale-conditional" in e for e in found), found)
        self.assertTrue(any("Turkish literal" in e for e in found), found)

    def test_turkish_in_comment_passes(self) -> None:
        self.write(
            "iosApp/ShareExtension/Share.swift",
            '// Örnek: "Tamam" yalnızca test verisinde geçer.\nText("Done")\n',
        )
        self.assertEqual(self.errors(), [], self.errors())


class TestLiveRepository(unittest.TestCase):
    def test_repository_passes(self) -> None:
        self.assertEqual(guard.findings(ROOT), [], guard.findings(ROOT))


if __name__ == "__main__":
    unittest.main()
