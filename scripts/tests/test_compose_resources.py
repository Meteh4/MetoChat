#!/usr/bin/env python3
"""Local tests for the Compose XML / generated offsets / iOS bundle diagnostic."""

from __future__ import annotations

import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).resolve().parents[1] / "verify-compose-resources.py"
SPEC = importlib.util.spec_from_file_location("compose_resource_check", SCRIPT)
assert SPEC and SPEC.loader
checker = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = checker
SPEC.loader.exec_module(checker)


class ComposeResourcesTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.repo = Path(self.temp.name)
        self.module = self.repo / "feature/chat/impl"
        self.xml = self.module / "src/commonMain/composeResources/values/strings.xml"
        self.xml.parent.mkdir(parents=True)
        self.xml.write_text(
            '<resources>\n'
            '  <string name="app_title">Hi</string>\n'
            '  <string name="1-kebab-case">Example</string>\n'
            '  <string name="price_$x">Cost</string>\n'
            '  <string name="chat_warning">Numbers don\'t match</string>\n'
            '  <plurals name="chat_count">\n'
            '    <item quantity="one">%1$d chat</item>\n'
            '    <item quantity="other">%1$d chats</item>\n'
            '  </plurals>\n'
            '</resources>\n',
            encoding="utf-8",
        )
        self.source = checker.source_file(self.xml)
        self.prepared = (
            self.module / checker.GENERATED /
            "preparedResources/commonMain/composeResources/values/strings.commonMain.cvr"
        )
        self.bundle = self.repo / "Products/MetoChat.app"
        self.packaged = (
            self.bundle / "compose-resources/composeResources/com.example.chat/values/strings.commonMain.cvr"
        )
        self.prepared.parent.mkdir(parents=True)
        self.packaged.parent.mkdir(parents=True)
        self.prepared.write_bytes(self.source.encoded)
        self.packaged.write_bytes(self.source.encoded)
        self.accessor_dir = (
            self.module / checker.GENERATED / "kotlin/commonMainResourceAccessors/com/example/chat"
        )
        self.accessor_dir.mkdir(parents=True)
        self._write_accessors()

    def _write_accessors(self, changed_offsets: dict[str, int] | None = None) -> None:
        changed_offsets = changed_offsets or {}
        records: dict[str, tuple[str, int, int]] = {}
        offset = 0
        for line in self.source.encoded.splitlines(keepends=True):
            if offset:
                kind, key, _ = line.split(b"|", 2)
                records[key.decode()] = (kind.decode(), offset, len(line) - 1)
            offset += len(line)
        for kind, cls in (("string", "StringResource"), ("plurals", "PluralStringResource")):
            generated = [
                'private const val MD: String = "composeResources/com.example.chat/"',
            ]
            for key, (record_kind, start, size) in records.items():
                if record_kind != kind:
                    continue
                identifier = checker.resource_identifier(key)
                escaped = identifier.replace("$", "${'$'}")
                property_name = f"`{identifier}`" if "$" in identifier else identifier
                generated += [
                    f'internal val Res.string.{property_name}: {cls} by lazy {{',
                    f'  {cls}("{kind}:{escaped}", "{escaped}", setOf(',
                    '    ResourceItem(setOf(), "${MD}values/strings.commonMain.cvr", '
                    f'{start + changed_offsets.get(key, 0)}, {size}),',
                    '  ))',
                    '}',
                ]
            (self.accessor_dir / f"{kind}.commonMain.kt").write_text(
                "\n".join(generated) + "\n", encoding="utf-8"
            )

    def test_source_and_bundle_match_for_strings_and_plurals(self) -> None:
        count, errors = checker.verify(self.repo, self.bundle)
        self.assertEqual(errors, [])
        self.assertEqual(count, 5)
        self.assertEqual(checker.verify(self.repo)[1], [])

    def test_malformed_base64_reports_resource_key(self) -> None:
        self.packaged.write_bytes(self.packaged.read_bytes().replace(b"SGk=", b"SGk?"))
        errors = checker.verify(self.repo, self.bundle)[1]
        self.assertTrue(any("string:app_title" in error and "invalid Base64" in error for error in errors), errors)

    def test_stale_accessors_report_wrong_byte_slice(self) -> None:
        self._write_accessors({"app_title": 1})
        errors = checker.verify(self.repo, self.bundle)[1]
        self.assertTrue(any("string:app_title" in error and "offset/size" in error for error in errors), errors)

    def test_stale_bundle_detected_even_when_old_base64_is_valid(self) -> None:
        self.packaged.write_bytes(self.packaged.read_bytes().replace(b"SGk=", b"WW8="))
        errors = checker.verify(self.repo, self.bundle)[1]
        self.assertTrue(any("(string:app_title) differs" in error for error in errors), errors)

    def test_stale_prepared_resources_detected_before_bundle_compare(self) -> None:
        self.prepared.write_bytes(self.prepared.read_bytes().replace(b"SGk=", b"WW8="))
        errors = checker.verify(self.repo, self.bundle)[1]
        self.assertTrue(any("prepared record" in error and "(string:app_title) differs" in error for error in errors), errors)

    def test_stale_accessor_key_or_missing_generated_files_are_reported(self) -> None:
        for file in self.accessor_dir.iterdir():
            file.unlink()
        errors = checker.verify(self.repo, self.bundle)[1]
        self.assertTrue(any("no generated accessors" in error for error in errors), errors)

    def test_duplicate_xml_key_is_rejected(self) -> None:
        self.xml.write_text('<resources><string name="x">1</string><string name="x">2</string></resources>')
        self.assertTrue(any("duplicate string:x" in error for error in checker.verify(self.repo)[1]))

    def test_turkish_locale_and_escaped_characters(self) -> None:
        xml = self.xml.parent.parent / "values-tr/strings.xml"
        xml.parent.mkdir()
        xml.write_text(
            '<resources><string name="greeting">MetoChat’e gönder\\n\\\\n</string></resources>',
            encoding="utf-8",
        )
        source = checker.source_file(xml)
        self.assertIn(b"string|greeting|", source.encoded)
        self.assertIn(b"values-tr", str(source.relative).encode())
        self.assertEqual(checker.verify(self.repo)[1], [])
        self.assertEqual(checker.handle_special_characters(r"A\nB\\nC"), "A\nB\\nC")
        prepared = self.prepared.parent.parent / "values-tr/strings.commonMain.cvr"
        prepared.parent.mkdir(parents=True)
        prepared.write_bytes(source.encoded)
        packaged = self.packaged.parent.parent / "values-tr/strings.commonMain.cvr"
        packaged.parent.mkdir(parents=True)
        packaged.write_bytes(source.encoded)
        record = source.encoded.splitlines(keepends=True)[1]
        offset = len(b"version:0\n")
        (self.accessor_dir / "Locale.commonMain.kt").write_text(
            'private const val MD: String = "composeResources/com.example.chat/"\n'
            'internal val Res.string.greeting: StringResource by lazy {\n'
            '  StringResource("string:greeting", "greeting", setOf(\n'
            '    ResourceItem(setOf(LanguageQualifier("tr")), '
            f'"${{MD}}values-tr/strings.commonMain.cvr", {offset}, {len(record) - 1}),\n'
            '  ))\n}\n',
            encoding="utf-8",
        )
        self.assertEqual(checker.verify(self.repo, self.bundle)[1], [])

    def test_framework_resource_root_precedes_app_fallback(self) -> None:
        framework = self.bundle / "Frameworks/Shared.framework/composeResources"
        framework.mkdir(parents=True)
        self.assertEqual(checker.bundle_resource_roots(self.bundle), [framework.parent])


if __name__ == "__main__":
    unittest.main()
