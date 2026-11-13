@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What this build can make of the database file on the device (P01-037).
 *
 * Since P01-036 there is no destructive fallback in either direction, so a file written by a newer build — or one this build cannot read at all — stops the app with an
 * exception instead of being recreated. That is the right failure, but it is not yet an *answer*: the person holding the phone sees a crash, not "your history is
 * intact, this version is older than the one that wrote it". This type is the answer the screen needs, and it is deliberately a value rather than an exception so it can
 * be published, observed and tested without a database.
 *
 * The rule the classification follows is fail-closed: anything that is not recognisably a version mismatch is [Corrupt], never [Ready]. Guessing "probably fine" about a
 * file the app could not read is how history gets erased by the next code path that tries harder.
 */
public sealed interface LocalDatabaseState {

    /** The file opens and validates: reads and writes may proceed. */
    public data object Ready : LocalDatabaseState

    /** Room refused to open the file because it holds a different schema version than this build supports. Nothing has been erased. */
    public data class Incompatible(val storedVersion: Int, val supportedVersion: Int) : LocalDatabaseState

    /** The file exists but is not a database this build can read. Recovering from this is a decision for the person, never for the code. */
    public data class Corrupt(val detail: String) : LocalDatabaseState
}

/**
 * Classifies an open failure as [LocalDatabaseState.Incompatible] or [LocalDatabaseState.Corrupt].
 *
 * Room's version mismatch arrives as `IllegalStateException("A migration from 22 to 21 was required but not found. …")`; the two numbers in that sentence are the ones the
 * screen needs, so they are read from the message rather than from a second source that could disagree with what Room actually did. The message is searched through the
 * cause chain because Room wraps the driver's failure more than once on some platforms.
 */
public fun localDatabaseStateOf(
    failure: Throwable,
    supportedVersion: Int = supportedSchemaVersion(),
): LocalDatabaseState {
    val messages = generateSequence(failure) { it.cause }.mapNotNull { it.message }.toList()
    for (message in messages) {
        MIGRATION_REQUIRED.find(message)?.let { match ->
            val (stored, target) = match.destructured
            val storedVersion = stored.toIntOrNull()
            val targetVersion = target.toIntOrNull()
            if (storedVersion != null && targetVersion != null) {
                return LocalDatabaseState.Incompatible(storedVersion = storedVersion, supportedVersion = supportedVersion)
            }
        }
    }
    val detail = messages.firstOrNull { it.isNotBlank() } ?: (failure::class.simpleName ?: "unknown failure")
    return LocalDatabaseState.Corrupt(detail = detail)
}

/** `true` only for [LocalDatabaseState.Ready]: every caller that writes should ask with this rather than compare itself. */
public val LocalDatabaseState.isUsable: Boolean
    get() = this == LocalDatabaseState.Ready

/** Something that answers what the database file is; a seam, so the state machine can be tested without a file. */
public fun interface LocalSchemaProbe {

    public suspend fun probe(): LocalDatabaseState
}

/**
 * Probes a built [MetoDatabase] by making it open and validate: Room validates the schema on the first real query, so a harmless read is the smallest honest probe.
 *
 * The query is a `metadata` read rather than a `PRAGMA`, because a `PRAGMA` on a connection Room has not validated would answer about the file and not about the schema
 * this build expects — and the question here is "can this build use this file", not "what version is stamped in it".
 */
public class RoomSchemaProbe(
    private val database: MetoDatabase,
    private val supportedVersion: Int = supportedSchemaVersion(),
) : LocalSchemaProbe {

    private val log = Logger.withTag("RoomSchemaProbe")

    public override suspend fun probe(): LocalDatabaseState {
        val opened = runCatching { database.metadataDao().get(MetadataEntity.OWNER_USER_ID) }
        return opened.fold(
            onSuccess = { LocalDatabaseState.Ready },
            onFailure = { failure ->
                log.w(failure) { "The local database did not open" }
                localDatabaseStateOf(failure, supportedVersion)
            },
        )
    }
}

/**
 * The published answer (P01-037): `null` while the probe is running, then whatever it found.
 *
 * It runs eagerly in an application scope at construction because the interesting moment is the first query, and the first query can happen before any screen exists. The
 * probe is suspend while Koin's `single` is not, which is why this is a holder that starts work rather than a `single<LocalDatabaseState>` — and why [state] is allowed to
 * be `null` instead of defaulting to a value nobody measured.
 */
public class LocalDatabaseAvailability(
    private val probe: LocalSchemaProbe,
    scope: CoroutineScope,
) {

    private val log = Logger.withTag("LocalDatabaseAvailability")
    private val current = MutableStateFlow<LocalDatabaseState?>(null)

    /** `null` = not measured yet. Anything else is a measurement, including "this file cannot be used". */
    public val state: StateFlow<LocalDatabaseState?> = current.asStateFlow()

    init {
        scope.launch {
            current.value = runCatching { probe.probe() }
                .onFailure { log.e(it) { "Probing the local database failed" } }
                .getOrElse { failure -> localDatabaseStateOf(failure) }
        }
    }
}

/** The schema version this build writes. A function rather than the constant, so the public API does not leak an internal one. */
public fun supportedSchemaVersion(): Int = MetoDatabase.VERSION

private val MIGRATION_REQUIRED = Regex("""A migration from (\d+) to (\d+) was required""")
