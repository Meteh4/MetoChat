"""Mutation cases for the Realtime-hint guard (P03-050).

Each case edits a *copy of the real tree* and re-runs the guard over it, so every rule here is proven to
fire on the code that would actually change — not on a fixture string the guard was written around. Three
cases are deliberately in the other direction: `test_shipped_tree_passes` proves the rules hold on the real
tree, `test_h1_refuses_to_pass_when_its_input_is_gone` proves a guard with nothing to read reports instead of
greening, and `test_h3_prose_about_the_envelope_is_not_a_violation` proves the rule does not mistake a
sentence about the rule for a use of the type — which is how lints get switched off.
"""

from __future__ import annotations

import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-realtime-hints-only.py")
SPEC = importlib.util.spec_from_file_location("verify_realtime_hints_only", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
verifier = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(verifier)

ROOT = Path(__file__).resolve().parents[1]

MESSAGE = f"{verifier.NETWORK}/message/SupabaseMessageRemoteDataSource.kt"
TYPING = f"{verifier.NETWORK}/message/SupabaseTypingRemoteDataSource.kt"
TYPING_DTO = f"{verifier.NETWORK}/message/dto/TypingEventDto.kt"
PRESENCE = f"{verifier.NETWORK}/presence/SupabasePresenceRemoteDataSource.kt"
USER = f"{verifier.NETWORK}/user/SupabaseUserRemoteDataSource.kt"
INTERFACES = f"{verifier.NETWORK}/message/MessageRemoteDataSource.kt"
LIVE_REPO = f"{verifier.DATA}/connectivity/RealtimeLiveUpdatesRepository.kt"
MLS_SYNC = f"{verifier.DATA}/device/MlsDeviceDirectorySource.kt"


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        for rel in verifier.WATCH_DIRS:
            shutil.copytree(ROOT / rel, self.root / rel)

    def mutate(self, rel: str, old: str, new: str, count: int = 1) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        self.assertEqual(count, text.count(old), f"mutation target appeared {text.count(old)}x in {rel}")
        path.write_text(text.replace(old, new, count), encoding="utf-8")

    def errors(self) -> list[str]:
        return verifier.check(self.root)[0]

    def fired(self, prefix: str) -> list[str]:
        return [e for e in self.errors() if e.startswith(prefix)]

    # ---- the tree as shipped -------------------------------------------------------------

    def test_shipped_tree_passes(self):
        self.assertEqual([], self.errors(), "\n".join(self.errors()))

    def test_derived_sets_are_reported_not_assumed(self):
        _, notes = verifier.check(self.root)
        joined = "\n".join(notes)
        self.assertIn("H1 scanned 6", joined)
        self.assertIn("SupabaseTypingRemoteDataSource.kt", joined)

    # ---- H1: a hint may not become a record ----------------------------------------------

    def test_h1_refuses_to_pass_when_its_input_is_gone(self):
        # A guard whose scan finds nothing must say so; silently green is how a rename retires a rule.
        for path in (self.root / "core/network/src/commonMain").rglob("Supabase*RemoteDataSource.kt"):
            path.unlink()
        fired = self.fired("H1")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("passing on nothing", fired[0])

    def test_h1_missing_by_name_input_hard_fails(self):
        with self.assertRaises(SystemExit):
            (self.root / verifier.CHANNELS).unlink()
            verifier.check(self.root)

    def test_h1_durable_signal_widens_to_a_payload_type(self):
        self.mutate(MESSAGE, "override fun messageChanges(conversationId: String): Flow<Unit> = channels.signals(",
                    "override fun messageChanges(conversationId: String): Flow<JsonElement> = channels.signals(")
        fired = self.fired("H1")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("P03-050 forbids", fired[0])

    def test_h1_type_inference_is_refused(self):
        # An inferred signal flow is how a widening slips past a reviewer: nothing on the declaration changes.
        self.mutate(MESSAGE, "override fun messageChanges(conversationId: String): Flow<Unit> = channels.signals(",
                    "override fun messageChanges(conversationId: String) = channels.signals(")
        fired = self.fired("H1")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("no visible return type", fired[0])

    def test_h1_waived_consumer_starts_returning_a_model(self):
        self.mutate(PRESENCE, "override fun observePresenceSignals(userId: String): Flow<String?> {",
                    "override fun observePresenceSignals(userId: String): Flow<JsonObject> {")
        fired = self.fired("H1")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("Flow<JsonObject>", fired[0])

    def test_h1_waived_dto_gains_a_data_field(self):
        # Typing may carry an id and a flag. Give it the commit and the hint has become the payload path.
        self.mutate(TYPING_DTO, '    @SerialName("is_typing") val isTyping: Boolean,',
                    '    @SerialName("is_typing") val isTyping: Boolean,\n'
                    '    @SerialName("commit") val commit: ByteArray,')
        fired = self.fired("H1")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("ByteArray", fired[0])

    # ---- H2: the exemption list is a claim about the whole tree ---------------------------

    def test_h2_new_payload_reader_is_not_waived(self):
        self.mutate(USER, "    override fun observeDataExportSignals(userId: String): Flow<Unit> =\n"
                         "        sharedChannels.signals(",
                         "    override fun observeDataExportSignals(userId: String): Flow<Unit> =\n"
                         "        sharedChannels.broadcasts(")
        fired = self.fired("H2")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("SupabaseUserRemoteDataSource.kt", fired[0])
        self.assertIn("do not just extend the dict", fired[0])

    def test_h2_stale_waiver_is_a_finding(self):
        self.mutate(TYPING, "channels.broadcasts(", "channels.signals(")
        fired = self.fired("H2")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("no longer calls", fired[0])

    # ---- H3: the peer's envelope stays in one file ----------------------------------------

    def test_h3_envelope_named_in_the_data_layer(self):
        self.mutate(LIVE_REPO, "import com.metoly.metochat.core.network.realtime.RealtimeConnection",
                    "import com.metoly.metochat.core.network.realtime.RealtimeConnection\n"
                    "import io.github.jan.supabase.realtime.BroadcastPayload")
        fired = self.fired("H3")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("RealtimeLiveUpdatesRepository.kt", fired[0])

    def test_h3_prose_about_the_envelope_is_not_a_violation(self):
        self.mutate(LIVE_REPO, "internal class RealtimeLiveUpdatesRepository(",
                    "// A BroadcastPayload is bytes a peer wrote; this class never sees one.\n"
                    "internal class RealtimeLiveUpdatesRepository(")
        self.assertEqual([], self.errors(), "\n".join(self.errors()))

    # ---- H4: the properties that make a lost or doubled hint survivable --------------------

    def test_h4_dropping_the_join_merge_strands_a_reconnect(self):
        self.mutate(verifier.CHANNELS, "entry.joins.filter { it > 0 }", "entry.joins.filter { it > 1 }")
        fired = self.fired("H4")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("join merge", fired[0])

    def test_h4_dropping_the_first_refresh_loses_data(self):
        self.mutate(verifier.PAGER, ".onStart { emit(Unit) }", "")
        fired = self.fired("H4")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("first refresh", fired[0])

    def test_h4_dropping_the_debounce_unbounds_the_burst(self):
        self.mutate(verifier.PAGER, ".debounce(REALTIME_REFRESH_DEBOUNCE_MILLIS)", "")
        self.assertEqual(1, len(self.fired("H4")), self.fired("H4"))

    def test_h4_unconflated_refresh_queue_restarts_rpcs(self):
        self.mutate(verifier.PAGER, "Channel<Unit>(capacity = Channel.CONFLATED)", "Channel<Unit>(capacity = 64)")
        fired = self.fired("H4")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("serial refresh", fired[0])

    # ---- H5: the protocol stream has no notification input --------------------------------

    def test_h5_hint_wired_into_the_mls_path(self):
        # The first step of consuming a notification is naming the topic, so that is what the rule refuses:
        # a Unit-typed signal here would pass H1 and still hand the protocol stream a client-chosen order.
        self.mutate(MLS_SYNC, "    suspend fun loadKeyPackages(",
                    "    private val topics = RealtimeTopics\n    suspend fun loadKeyPackages(")
        self.assertEqual([], self.fired("H1"), self.fired("H1"))
        fired = self.fired("H5")
        self.assertTrue(any("MlsDeviceDirectorySource.kt" in e for e in fired), fired)

    def test_h5_commit_stream_loses_its_paged_source(self):
        self.mutate(MLS_SYNC, '"get_mls_group_commit_events"', '"fetch_mls_group_commit_events"')
        fired = self.fired("H5")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("P03-051", fired[0])

    # ---- H6: the interface is what a repository reads --------------------------------------

    def test_h6_interface_widens_while_the_implementation_stays_unit(self):
        self.mutate(INTERFACES, "    public fun messageChanges(conversationId: String): Flow<Unit>",
                    "    public fun messageChanges(conversationId: String): Flow<StoredMessageDto>")
        fired = self.fired("H6")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("a repository reads the interface", fired[0])


if __name__ == "__main__":
    unittest.main()
