@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/**
 * P01-037: what the app knows about the database file it cannot use.
 *
 * The classification is the part that decides whether a person is offered recovery or a crash, so it is tested against the failures Room actually produces rather than
 * against an abstraction of them. The state holder is tested with a probe that fails, because "the probe itself threw" is the case that would otherwise publish `Ready`
 * by accident.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalDatabaseStateTest {

    @Test
    fun aMissingMigrationNamesBothVersions() {
        val failure = IllegalStateException(
            "A migration from 22 to 21 was required but not found. " +
                "Please provide the necessary Migration path via addMigrations().",
        )

        assertEquals(
            LocalDatabaseState.Incompatible(storedVersion = 22, supportedVersion = 21),
            localDatabaseStateOf(failure, supportedVersion = 21),
        )
    }

    @Test
    fun aFileThatIsNotADatabaseIsCorruptionNotAVersionMismatch() {
        val failure = IllegalStateException("file is not a database (code 26 SQLITE_NOTADB)")

        val state = localDatabaseStateOf(failure)

        if (state !is LocalDatabaseState.Corrupt) fail("a file SQLite cannot parse was classified as $state")
        assertTrue("not a database" in state.detail, "the detail lost the reason: ${state.detail}")
    }

    @Test
    fun aWrappedFailureIsStillRecognisedThroughItsCause() {
        val failure = IllegalStateException("Opening the database failed", IllegalStateException("file is not a database"))

        assertTrue(localDatabaseStateOf(failure) is LocalDatabaseState.Corrupt, "the cause chain was not searched")
    }

    @Test
    fun anUnrecognisedFailureIsNotTreatedAsUsable() {
        // The rule the whole box rests on: this code never answers "probably fine" about a file it could not read.
        val state = localDatabaseStateOf(IllegalStateException("something else entirely"))

        assertTrue(state is LocalDatabaseState.Corrupt, "an unknown failure became $state")
        assertFalse(state.isUsable, "an unknown failure must never be usable")
    }

    @Test
    fun aProbeThatSucceedsPublishesReady() = runTest {
        // The probe is held at a gate, so "nothing is published until it answers" is observed rather than assumed. The scope is eager: with a real scheduler in
        // the way this test would be asking about coroutine dispatch, and the first version of it answered that question instead of the one it was written for.
        val gate = CompletableDeferred<LocalDatabaseState>()
        val availability = LocalDatabaseAvailability(
            probe = LocalSchemaProbe { gate.await() },
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        assertTrue(availability.state.value == null, "the state was answered before the probe ran: ${availability.state.value}")
        gate.complete(LocalDatabaseState.Ready)

        assertEquals(LocalDatabaseState.Ready, availability.state.value)
    }

    @Test
    fun aProbeThatThrowsPublishesCorruptionRatherThanStayingSilent() = runTest {
        val availability = LocalDatabaseAvailability(
            probe = LocalSchemaProbe { throw IllegalStateException("the driver is missing") },
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        val state = availability.state.value
        assertTrue(state is LocalDatabaseState.Corrupt, "a probe that threw left the app with $state")
    }
}
