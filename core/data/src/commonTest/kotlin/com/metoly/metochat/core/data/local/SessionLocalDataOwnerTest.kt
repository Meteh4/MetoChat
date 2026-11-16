@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.e2ee.VaultEraser
import com.metoly.metochat.core.data.e2ee.VaultEraseOutcome
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.data.message.FakeSessionRepository
import com.metoly.metochat.core.database.LocalDataEraser
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Whose data the device holds, and what leaves with it (PROJECT_RULES §8.8, P06-017).
 *
 * The owner decision itself is old behaviour; what these cases add is the reach of the erase. Signing out is the one moment the device
 * promises to hold nothing of that account, and until this change the decrypted copies an image loader had left in the cache stayed behind
 * — the plaintext of protected photos, kept after the account it belonged to was gone.
 *
 * The wipe itself is proved without any of this, in [AccountFilesTest], which calls it directly. What is left here is the decision around
 * it: which `AuthState` changes erase, and what the device holds afterwards. Failures are thrown as `check` — an `IllegalStateException`
 * whose text carries the observed state — because a bare `AssertionError` at the test's entry line names the test and nothing else, and that
 * is what the first two runs of this file produced.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionLocalDataOwnerTest {

    @Test
    fun aSignedOutStartErasesTheDecryptedCopiesTheCacheHeld() = runTest {
        // The device comes up signed out with a cache left by the account that was signed in before it: that account's plaintext does not
        // survive the first decision. Only the first emission is needed here — see P06-070 for why the transition is a separate question.
        val files = FakeLocalFileStore()
        files.write(files.downloadsDirectory(), SEALED_PHOTO, BYTES)
        val erased = mutableListOf<String>()
        val owner = localDataOwner(session = FakeSessionRepository(userId = null), files = files, erased = erased)

        advanceUntilIdle()

        check(owner.userId.value == null) { "a signed-out device published an owner: ${owner.userId.value}" }
        check(erased.isNotEmpty()) { "a signed-out device did not erase its database; owner=${owner.userId.value}" }
        assertTrue(
            files.files.keys.none { it.startsWith(files.downloadsDirectory()) },
            "the plaintext of a protected photo does not outlive the account it belonged to; files=${files.files.keys}",
        )
    }

    @Test
    fun aStartAsTheStoredOwnerKeepsTheCache() = runTest {
        // The other direction: the data belongs to whoever is signed in, so an offline start shows it at once and erases nothing.
        val files = FakeLocalFileStore()
        val cached = files.write(files.downloadsDirectory(), SEALED_PHOTO, BYTES)
        val erased = mutableListOf<String>()
        val owner = localDataOwner(session = FakeSessionRepository(userId = OWNER), files = files, erased = erased)

        advanceUntilIdle()

        check(owner.userId.value == OWNER && erased.isEmpty()) {
            "a start as the stored owner erased: owner=${owner.userId.value} erased=$erased"
        }
        check(files.files.containsKey(cached)) { "the cache did not survive a plain start: files=${files.files.keys}" }
    }

    @Test
    fun switchingAccountsErasesTheCacheBeforeTheNewOwnerIsPublished() = runTest {
        // A different account signs in on this device: everything of the previous one goes, cache included, and only then is the new
        // owner published — so no read can see this account's rows against the other account's files.
        val session = FakeSessionRepository(userId = OTHER)
        val files = FakeLocalFileStore()
        files.write(files.downloadsDirectory(), SEALED_PHOTO, BYTES)
        val erased = mutableListOf<String>()
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to OWNER)
        val owner = SessionLocalDataOwner(
            sessionRepository = session,
            metadata = metadata,
            eraser = recorder(erased),
            vault = VaultEraser { VaultEraseOutcome.Complete },
            files = files,
            applicationScope = backgroundScope,
        ).also { runCurrent() }

        advanceUntilIdle()

        check(owner.userId.value == OTHER) { "the new owner was not published: ${owner.userId.value} erased=$erased" }
        check(erased.size == 1) { "the previous account's data is erased exactly once: erased=$erased" }
        assertTrue(
            files.files.keys.none { it.startsWith(files.downloadsDirectory()) },
            "the previous account's decrypted copies go with it; files=${files.files.keys}",
        )
    }

    @Test
    fun aSignOutWhileTheAppIsRunningErasesTheCache() = runTest {
        // P06-070: the transition, driven eagerly. `UnconfinedTestDispatcher` runs the collector as soon as the state changes, so this asks
        // only whether the code reacts to a second emission — not whether `advanceUntilIdle` reached the resumed collector, which is what the
        // earlier attempt could not separate from a real gap.
        val session = FakeSessionRepository(userId = OWNER)
        val files = FakeLocalFileStore()
        files.write(files.downloadsDirectory(), SEALED_PHOTO, BYTES)
        val erased = mutableListOf<String>()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        try {
            val owner = localDataOwner(session = session, files = files, erased = erased, scope = scope)
            check(owner.userId.value == OWNER) { "the stored owner was not published: ${owner.userId.value} erased=$erased" }

            session.authState.value = AuthState.SignedOut

            check(owner.userId.value == null) {
                "a signed-out device published an owner: ${owner.userId.value} erased=$erased"
            }
            check(erased.isNotEmpty()) { "the erase did not run for the transition; erased=$erased" }
            assertTrue(
                files.files.keys.none { it.startsWith(files.downloadsDirectory()) },
                "a sign-out left the decrypted copies behind; files=${files.files.keys}",
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun anEraseFailureDoesNotHandTheDeviceToTheNextAccount() = runTest {
        // A switch from the stored owner to somebody else, where the erase throws. Publishing the new owner here would let one account read the other's rows.
        val session = FakeSessionRepository(userId = OTHER)
        val files = FakeLocalFileStore()
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to STORED_OWNER)
        val eraser = object : LocalDataEraser {
            var fail = true
            override suspend fun eraseAll() {
                if (fail) throw IllegalStateException("the erase failed")
            }
        }
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        try {
            val owner = SessionLocalDataOwner(
                sessionRepository = session,
                metadata = metadata,
                eraser = eraser,
                vault = VaultEraser { VaultEraseOutcome.Complete },
                files = files,
                applicationScope = scope,
            )

            check(owner.userId.value == null) { "a failed erase handed the device to the next account: ${owner.userId.value}" }
            check(owner.state.value == LocalOwnerState.EraseFailed(OTHER)) { "the failure was not published as a state: ${owner.state.value}" }
            check(metadata.rows.value[MetadataEntity.OWNER_USER_ID] == STORED_OWNER) { "the owner row changed on a failed erase: ${metadata.rows.value}" }

            eraser.fail = false
            session.authState.value = AuthState.SignedOut
            session.authState.value = AuthState.SignedIn(
                AuthUser(id = OTHER, email = "other@example.test", displayName = "Other", avatarUrl = null),
            )

            check(owner.userId.value == OTHER) { "a retry that succeeded did not hand the device over: ${owner.userId.value} state=${owner.state.value}" }
            check(owner.state.value == LocalOwnerState.Active(OTHER)) { "the state did not become Active after a successful erase: ${owner.state.value}" }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aFailedSignOutEraseLeavesNoOwnerRatherThanLookingEmpty() = runTest {
        val session = FakeSessionRepository(userId = OWNER)
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to STORED_OWNER)
        val eraser = object : LocalDataEraser {
            override suspend fun eraseAll(): Unit = throw IllegalStateException("storage is gone")
        }
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        try {
            val owner = SessionLocalDataOwner(
                sessionRepository = session,
                metadata = metadata,
                eraser = eraser,
                vault = VaultEraser { VaultEraseOutcome.Complete },
                files = FakeLocalFileStore(),
                applicationScope = scope,
            )
            check(owner.userId.value == OWNER) { "the stored owner was not published: ${owner.userId.value}" }

            session.authState.value = AuthState.SignedOut

            check(owner.userId.value == null) { "a failed sign-out erase kept an owner: ${owner.userId.value}" }
            check(owner.state.value == LocalOwnerState.EraseFailed(null)) {
                "a failed erase must be distinguishable from an empty device; state=${owner.state.value}"
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aFileWipeThatFailsBlocksTheHandoverEvenWhenTheDatabaseWasErased() = runTest {
        // P01-033: the database erase succeeds and the cache deletion throws. Until this change the failure was a log line and the account switch went ahead,
        // handing the next account a device that still held the previous one's plaintext.
        val session = FakeSessionRepository(userId = OTHER)
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to STORED_OWNER)
        val stored = FakeLocalFileStore()
        stored.write(stored.downloadsDirectory(), SEALED_PHOTO, BYTES)
        val files = object : LocalFileStore by stored {
            override suspend fun delete(path: String) {
                if (path == stored.downloadsDirectory()) throw IllegalStateException("the cache cannot be written to")
                stored.delete(path)
            }
        }
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        try {
            val owner = SessionLocalDataOwner(
                sessionRepository = session,
                metadata = metadata,
                eraser = object : LocalDataEraser {
                    override suspend fun eraseAll() = Unit
                },
                vault = VaultEraser { VaultEraseOutcome.Complete },
                files = files,
                applicationScope = scope,
            )

            check(owner.userId.value == null) { "a failed file wipe handed the device over: ${owner.userId.value}" }
            check(owner.state.value == LocalOwnerState.EraseFailed(OTHER)) { "the file failure did not reach the erase outcome: ${owner.state.value}" }
            check(metadata.rows.value[MetadataEntity.OWNER_USER_ID] == STORED_OWNER) {
                "a half-finished erase recorded the new owner: ${metadata.rows.value}"
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun everyEraseAdvancesTheGenerationSoQueuedWorkGoesStale() = runTest {
        // P01-027: the generation is what distinguishes "the same account" from "the same account after its data was erased and rebuilt".
        val session = FakeSessionRepository(userId = OWNER)
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        try {
            val owner = localDataOwner(session = session, files = FakeLocalFileStore(), erased = mutableListOf(), scope = scope)
            val before = owner.generation.value

            session.authState.value = AuthState.SignedOut

            check(owner.generation.value == before + 1) { "an erase left the generation unchanged: ${before} -> ${owner.generation.value}" }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aVaultEraseThatCannotVerifyEveryNameBlocksTheHandover() = runTest {
        // P01-030: the tables and files are erasable; the secrets are what a sign-out most needs to be sure about. A name that does not read back as absent is a failed
        // erase, not a warning in a log.
        val session = FakeSessionRepository(userId = OTHER)
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to STORED_OWNER)
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        try {
            val owner = SessionLocalDataOwner(
                sessionRepository = session,
                metadata = metadata,
                eraser = object : LocalDataEraser {
                    override suspend fun eraseAll() = Unit
                },
                vault = VaultEraser { VaultEraseOutcome.Incomplete(listOf("record-master-key")) },
                files = FakeLocalFileStore(),
                applicationScope = scope,
            )

            check(owner.userId.value == null) { "a failed vault erase handed the device over: ${owner.userId.value}" }
            check(owner.state.value == LocalOwnerState.EraseFailed(OTHER)) { "the vault failure did not reach the erase outcome: ${owner.state.value}" }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun ownerScopedWorkThatWillNotStopBlocksTheHandover() = runTest {
        // P01-028: cancellation is cooperative. A job still running may still write, so the erase is failed rather than run underneath it.
        val session = FakeSessionRepository(userId = OWNER)
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to STORED_OWNER)
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val work = OwnerWorkRegistry()
        try {
            val owner = SessionLocalDataOwner(
                sessionRepository = session,
                metadata = metadata,
                eraser = object : LocalDataEraser {
                    override suspend fun eraseAll() = Unit
                },
                vault = VaultEraser { VaultEraseOutcome.Complete },
                files = FakeLocalFileStore(),
                applicationScope = scope,
                ownerWork = work,
            )
            check(owner.userId.value == OWNER) { "the stored owner was not published: ${owner.userId.value}" }
            work.track(
                scope.launch {
                    try {
                        while (true) delay(1.seconds)
                    } finally {
                        withContext(NonCancellable) { delay(30.seconds) }
                    }
                },
            )

            session.authState.value = AuthState.SignedOut
            advanceUntilIdle()

            check(owner.state.value == LocalOwnerState.EraseFailed(null)) { "stuck work did not block the erase: ${owner.state.value}" }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun anAccountSwitchCancelsOwnerWorkAndStartsItAgainForTheNewOwner() = runTest {
        // P01-028 end to end through the real owner: register, let the switch erase, and require the work to have been started a second time — once for the account
        // that left, once for the one that stayed. This is the cycle the registry alone cannot prove.
        val session = FakeSessionRepository(userId = OTHER)
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to STORED_OWNER)
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val work = OwnerWorkRegistry()
        var starts = 0
        try {
            work.trackRestartable(
                RestartableWork {
                    starts += 1
                    scope.launch { delay(60.seconds) }
                },
            )
            val owner = SessionLocalDataOwner(
                sessionRepository = session,
                metadata = metadata,
                eraser = object : LocalDataEraser {
                    override suspend fun eraseAll() = Unit
                },
                vault = VaultEraser { VaultEraseOutcome.Complete },
                files = FakeLocalFileStore(),
                applicationScope = scope,
                ownerWork = work,
            )
            advanceUntilIdle()

            check(owner.userId.value == OTHER) { "the switch did not complete: owner=${owner.userId.value} state=${owner.state.value}" }
            check(starts == 2) { "owner work was started $starts times; a cancelled registration must be started again for the new owner" }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aRetryAfterTheBlockingWorkStopsHandsTheDeviceOver() = runTest {
        // P01-037's retry, at the layer that owns the state: the first erase is blocked by work that will not stop, and the second one — after the registry has let it
        // go — completes the handover instead of leaving the device stuck for good.
        val session = FakeSessionRepository(userId = OTHER)
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to STORED_OWNER)
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val work = OwnerWorkRegistry()
        try {
            work.track(
                scope.launch {
                    try {
                        while (true) delay(1.seconds)
                    } finally {
                        withContext(NonCancellable) { delay(30.seconds) }
                    }
                },
            )
            val owner = SessionLocalDataOwner(
                sessionRepository = session,
                metadata = metadata,
                eraser = object : LocalDataEraser {
                    override suspend fun eraseAll() = Unit
                },
                vault = VaultEraser { VaultEraseOutcome.Complete },
                files = FakeLocalFileStore(),
                applicationScope = scope,
                ownerWork = work,
            )
            advanceUntilIdle()
            check(owner.state.value == LocalOwnerState.EraseFailed(OTHER)) { "the first erase was not blocked: ${owner.state.value}" }

            check(owner.retryErase()) { "the retry did not complete the handover; state=${owner.state.value}" }
            check(owner.userId.value == OTHER) { "the retry left the device without an owner: ${owner.userId.value}" }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aRetryWithNothingToRetryAnswersFalseInsteadOfPretending() = runTest {
        val owner = localDataOwner(
            session = FakeSessionRepository(userId = OWNER),
            files = FakeLocalFileStore(),
            erased = mutableListOf(),
        )

        check(!owner.retryErase()) { "an owner with no failed erase reported a successful retry" }
    }

    @Test
    fun aFailedHandoverCannotBeReplayedOnceADifferentAccountOwnsTheDevice() = runTest {
        // P02-033. The hazard is a pending cleanup record outliving the session that wrote it: A signs out,
        // the erase fails, and B signs in on the same device. If a retry could still see A's record, one
        // later tap would wipe B's data in A's name -- one account's authority mutating another's cleanup
        // record. What prevents it is structural: the single `failedHandover` slot is written only by the
        // *current* failure (`LocalDataOwner.kt:179-182`) and cleared only by the *current* success (`:242`),
        // and B's sign-in runs its own handover through the same `erase(newOwner)` path (`:145-151`). That is
        // an argument until a case runs it, which is what this is.
        val session = FakeSessionRepository(userId = OWNER)
        val erased = mutableListOf<String>()
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to STORED_OWNER)
        // Driven the way this file's multi-transition cases are (`:188-208`, `:377-407`), not with the harness:
        // an `UnconfinedTestDispatcher` scope runs the collector through its `map` -> `distinctUntilChanged` ->
        // `collectLatest` hops as each `AuthState` is assigned, so each step below is asserted after the
        // transition that caused it. `advanceUntilIdle()` stays as the settle between steps. Runs 9 and 10 both
        // failed against `backgroundScope` + a single `runCurrent()`, so the theory that one drain was all this
        // case needed is dead; this shape is the one the neighbours prove.
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        try {
            val owner = SessionLocalDataOwner(
                sessionRepository = session,
                metadata = metadata,
                eraser = FirstCallFailingEraser(erased),
                vault = VaultEraser { VaultEraseOutcome.Complete },
                files = FakeLocalFileStore(),
                applicationScope = scope,
            )
            advanceUntilIdle()

            assertTrue(
                owner.state.value == LocalOwnerState.Active(OWNER),
                "the device did not start with its owner: ${owner.state.value}",
            )
            assertTrue(erased.isEmpty(), "an unchanged owner triggered an erase: $erased")

            // A signs out and the store refuses the erase: A's handover is now the pending one, blocked.
            session.authState.value = AuthState.SignedOut
            advanceUntilIdle()
            assertTrue(
                owner.state.value == LocalOwnerState.EraseFailed(to = null),
                "A's sign-out did not end blocked as expected: ${owner.state.value}",
            )

            // B signs in. Its own handover succeeds, and that success is what empties the pending slot.
            session.authState.value = AuthState.SignedIn(AuthUser(id = OTHER))
            advanceUntilIdle()
            assertTrue(owner.userId.value == OTHER, "B never became the owner: ${owner.userId.value}")
            assertTrue(
                owner.state.value == LocalOwnerState.Active(OTHER),
                "B's handover did not complete: ${owner.state.value}",
            )

            // The box's acceptance, stated as an observation: nothing of A's is left to replay. The retry has to
            // answer `false` *and* leave the store alone; the size check is what keeps this about the acceptance
            // rather than about which number my eraser's counter happened to reach.
            val beforeRetry = erased.size
            assertTrue(
                !owner.retryErase(),
                "A's failed handover was still replayable after B owned the device: ${owner.state.value}",
            )
            assertTrue(
                erased.size == beforeRetry,
                "the retry touched the store again with nothing pending: $erased",
            )
            assertTrue(erased == listOf("database-2"), "unexpected erase activity: $erased")
        } finally {
            scope.cancel()
        }
    }

    /** A store that fails the first erase it is asked for and completes every later one. */
    private class FirstCallFailingEraser(private val erased: MutableList<String>) : LocalDataEraser {
        private var calls = 0

        override suspend fun eraseAll() {
            calls += 1
            if (calls == 1) throw IllegalStateException("the database is offline")
            erased += "database-$calls"
        }
    }


    private fun TestScope.localDataOwner(
        session: FakeSessionRepository,
        files: FakeLocalFileStore,
        erased: MutableList<String>,
        scope: CoroutineScope = backgroundScope,
    ): SessionLocalDataOwner {
        val metadata = FakeMetadataDao()
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to STORED_OWNER)
        return SessionLocalDataOwner(
            sessionRepository = session,
            metadata = metadata,
            eraser = recorder(erased),
            vault = VaultEraser { VaultEraseOutcome.Complete },
            files = files,
            applicationScope = scope,
        ).also { runCurrent() }
    }

    private fun recorder(erased: MutableList<String>) = object : LocalDataEraser {
        override suspend fun eraseAll() {
            erased += "database"
        }
    }

    private companion object {
        val BYTES = ByteArray(4) { it.toByte() }
        const val OWNER = "owner"
        const val OTHER = "somebody-else"
        const val STORED_OWNER = "owner"
        const val SEALED_PHOTO = "sealed-photo.png"
    }
}
