"""Mutation cases for the RPC parameter contract gate.

The rules exist because a PostgREST call is bound by *name*, at runtime, with nothing between the two files to
notice. Each case breaks one side of one name and expects the finding that describes it — and two cases exist
because the scanner itself was wrong first: it saw 61 of 83 call sites, and it read a `drop function` signature as
the live one.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-rpc-parameter-contract.py")
SPEC = importlib.util.spec_from_file_location("verify_rpc_parameter_contract", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
MSG = f"{guard.NETWORK}/message/SupabaseMessageRemoteDataSource.kt"
GROUP_KEY = f"{guard.NETWORK}/e2ee/SupabaseGroupKeyRemoteDataSource.kt"
PRESENCE = f"{guard.NETWORK}/presence/SupabasePresenceRemoteDataSource.kt"
CARRIER = f"{guard.NETWORK}/presence/dto/PresenceRpcDtos.kt"
PRIVACY = "supabase/migrations/20261102120000_last_seen_privacy.sql"
HARDENING = "supabase/migrations/20261114144144_mls_group_lifecycle_runtime_hardening.sql"
REPLIES = "supabase/migrations/20270118120200_encrypted_message_replies.sql"
REL = [MSG, GROUP_KEY, PRESENCE, CARRIER, HARDENING, REPLIES, PRIVACY, guard.TEST, guard.JSON_FILE]
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="rpc-contract-"))
    for rel in REL:
        (root / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / rel, root / rel)
    (root / guard.MIG).mkdir(parents=True, exist_ok=True)
    keep = {Path(r).name for r in (HARDENING, REPLIES)}
    for extra in sorted((ROOT / guard.MIG).glob("*.sql")):
        if extra.name not in keep:
            shutil.copy2(extra, root / guard.MIG / extra.name)
    STAGED.append(root)
    return root


def mutate(rel: str, old: str, new: str, root: Path | None = None, expect: int = 1) -> Path:
    root = root or stage()
    path = root / rel
    text = path.read_text(encoding="utf-8")
    assert text.count(old) >= expect, f"needle {old[:50]!r} occurs {text.count(old)}× in {rel}"
    path.write_text(text.replace(old, new, expect), encoding="utf-8")
    return root


def carrier_span(text: str, cls: str) -> tuple[int, int]:
    """Offsets of the constructor parentheses of `data class cls(` in `text`.

    Every carrier case has to be pinned to this span. The reason is a failure of my own: the first two carrier cases
    mutated a needle that existed in `PresenceRpcDtos.kt` but belonged to a *response* DTO in the same file, so each
    one edited a class the RPC never passes, changed real text, proved nothing, and left `findings` empty. `mutate()`'s
    "needle occurs at least once" guard cannot see that — an occurrence is not the same thing as the right occurrence.
    """
    m = re.search(rf"data class\s+{cls}\s*\(", text)
    assert m, f"{cls} is not a data class in this file"
    _blob, end = guard.balanced(text, m.end() - 1, "(", ")")
    return m.end() - 1, end


def mutate_carrier(rel: str, cls: str, old: str, new: str, root: Path | None = None) -> Path:
    """Replace `old` with `new`, but only inside the constructor of carrier class `cls`."""
    root = root or stage()
    path = root / rel
    text = path.read_text(encoding="utf-8")
    start, end = carrier_span(text, cls)
    inner = text[start:end]
    assert inner.count(old) == 1, f"{old[:40]!r} occurs {inner.count(old)}\u00d7 inside {cls}(...), not once"
    path.write_text(text[:start] + inner.replace(old, new, 1) + text[end:], encoding="utf-8")
    return root


class Case(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()

    def test_real_repository_is_clean(self):
        self.assertEqual([], guard.findings(ROOT))

    def test_every_call_site_is_seen(self):
        sites = guard.call_sites(ROOT)
        self.assertEqual(guard.raw_rpc_count(ROOT), len(sites))
        self.assertEqual(83, len(sites))
        self.assertEqual(0, sum(1 for s in sites if s["unresolved"]))

    def test_a_dropped_function_is_a_finding(self):
        root = mutate(MSG, '"send_group_encrypted_message",', '"send_group_encrypted_message_v2",')
        self.assertTrue(any("R1:" in f and "no migration installs" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_a_renamed_sql_parameter_is_a_finding_on_both_sides(self):
        # The migration renames `p_signature`; the client still sends it and no longer sends what the function wants.
        root = mutate(REPLIES, "    p_signature text,\n    p_epoch integer,", "    p_sender_sig text,\n    p_epoch integer,")
        found = guard.findings(root)
        self.assertTrue(any("R2:" in f and '"p_signature"' in f for f in found), found)
        self.assertTrue(any("R3:" in f and "`p_sender_sig`" in f for f in found), found)

    def test_a_new_required_parameter_without_a_client_key_is_a_finding(self):
        root = mutate(REPLIES, "    p_kind public.message_kind default 'text',\n    p_reply_to_id uuid default null\n)\nreturns public.messages\nlanguage plpgsql\nsecurity definer\nset search_path = ''\nas $$\ndeclare\n    me uuid := auth.uid();\n    saved public.messages;\n    conversation_kind public.conversation_kind;\n    encryption_enabled boolean;\n    current_epoch integer;\n    member_count integer;",
                      "    p_kind public.message_kind default 'text',\n    p_reply_to_id uuid default null,\n    p_delivery_tag text\n)\nreturns public.messages\nlanguage plpgsql\nsecurity definer\nset search_path = ''\nas $$\ndeclare\n    me uuid := auth.uid();\n    saved public.messages;\n    conversation_kind public.conversation_kind;\n    encryption_enabled boolean;\n    current_epoch integer;\n    member_count integer;")
        self.assertTrue(any("R3:" in f and "p_delivery_tag" in f for f in guard.findings(root)), guard.findings(root))

    def test_a_carrier_key_rename_is_a_finding(self):
        # The carriers name their keys `p_visibility` themselves, so a typo is invisible to Kotlin and fatal at
        # runtime — which is the whole reason this rule reads carriers at all.
        root = mutate_carrier(CARRIER, "SetPresenceVisibilityParams", '@SerialName("p_visibility")',
                              '@SerialName("p_visibilty")')
        found = guard.findings(root)
        self.assertTrue(any("R2:" in f and "visibilty" in f for f in found), found)
        self.assertTrue(any("R3:" in f and "p_visibility" in f for f in found), found)

    def test_the_same_key_on_a_response_dto_is_nobody_s_defect(self):
        # The discrimination the span exists for: `@SerialName("visibility")` is a real line in the same file, on a
        # DTO the datasource *decodes*. Renaming it must not be reported, because no RPC parameter is named that and
        # no carrier passes it. A rule that flags this is not checking the contract, it is grepping.
        root = stage()
        path = root / CARRIER
        text = path.read_text(encoding="utf-8")
        assert text.count('@SerialName("visibility")') == 1
        path.write_text(text.replace('@SerialName("visibility")', '@SerialName("visibilty")', 1), encoding="utf-8")
        self.assertEqual([], guard.findings(root))

    def test_a_carrier_default_colliding_with_the_sql_default_is_a_finding(self):
        root = stage()
        # `val visibility: String,` occurs twice in this file, and defaulting the *other* one is nobody's defect, so
        # the case asks `mutate_carrier` to put the default inside `SetPresenceVisibilityParams`' constructor alone.
        assert (root / CARRIER).read_text(encoding="utf-8").count("val visibility: String,") == 2
        mutate_carrier(CARRIER, "SetPresenceVisibilityParams", "val visibility: String,",
                       'val visibility: String = "online",', root)
        sp = root / PRIVACY
        sql = sp.read_text(encoding="utf-8")
        assert "    p_visibility text\n" in sql
        sp.write_text(sql.replace("    p_visibility text\n", "    p_visibility text default 'online'\n", 1),
                      encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("R6:" in f and "p_visibility" in f for f in found), found)
        # And the non-colliding default is nobody's business: a different word is just a default.
        other = stage()
        mutate_carrier(CARRIER, "SetPresenceVisibilityParams", "val visibility: String,",
                       'val visibility: String = "away",', other)
        sp2 = other / PRIVACY
        s2 = sp2.read_text(encoding="utf-8")
        sp2.write_text(s2.replace("    p_visibility text\n", "    p_visibility text default 'online'\n", 1),
                       encoding="utf-8")
        self.assertEqual([], guard.findings(other))

    def test_encode_defaults_true_releases_the_carrier_rule(self):
        root = stage()
        path = root / guard.JSON_FILE
        text = path.read_text(encoding="utf-8")
        assert "coerceInputValues = true" in text
        path.write_text(text.replace("coerceInputValues = true",
                                     "coerceInputValues = true\n    encodeDefaults = true", 1), encoding="utf-8")
        self.assertTrue(guard.encodes_defaults(root))
        self.assertEqual([], guard.findings(root))

    def test_an_unresolvable_name_must_be_exempted(self):
        root = mutate(PRESENCE, "        const val RPC_GET_MY_ONLINE_PEERS", "        val RPC_GET_MY_ONLINE_PEERS")
        found = guard.findings(root)
        self.assertTrue(any("R0:" in f and "cannot resolve" in f.replace("resolve to", "resolve") for f in found),
                        found)

    def test_a_stale_exemption_is_a_finding(self):
        root = stage()
        guard.EXEMPT["core/network/src/commonMain/kotlin/com/metoly/metochat/core/network/presence/"
                     "SupabasePresenceRemoteDataSource.kt:no_such_rpc"] = "leftover"
        try:
            self.assertTrue(any("R4:" in f for f in guard.findings(root)), guard.findings(root))
        finally:
            guard.EXEMPT.clear()

    def test_the_request_test_keeps_its_real_assertions(self):
        root = mutate(guard.TEST, '        assertEquals("text", request.kind)\n', "")
        self.assertTrue(any("R5:" in f and "carrier default" in f for f in guard.findings(root)), guard.findings(root))
        other = mutate(guard.TEST, "        val message = SupabaseJson.decodeFromString(",
                       "        val row = SupabaseJson.encodeToJsonElement(request).jsonObject\n"
                       "        val message = SupabaseJson.decodeFromString(")
        self.assertTrue(any("R5:" in f and "encodes a request DTO again" in f for f in guard.findings(other)),
                        guard.findings(other))
        # The rule reads code, not prose. The file now *explains* the abandoned assertion inside a comment, and a
        # raw-text grep would report that explanation as a relapse — which punishes exactly the documentation this
        # failure needs.
        explained = mutate(guard.TEST, "        val request = SendGroupEncryptedMessageRequestDto(",
                           "        // SupabaseJson.encodeToJsonElement(dto) is what this file used to call.\n"
                           "        val request = SendGroupEncryptedMessageRequestDto(")
        self.assertEqual([], guard.findings(explained))

    def test_a_commented_call_site_does_not_count(self):
        root = stage()
        path = root / MSG
        path.write_text(path.read_text(encoding="utf-8") +
                        "\n// retired: supabase.postgrest.rpc(\"obsolete_rpc_name\")\n", encoding="utf-8")
        self.assertEqual(guard.raw_rpc_count(root), len(guard.call_sites(root)))
        self.assertEqual([], guard.findings(root))


if __name__ == "__main__":
    unittest.main()
