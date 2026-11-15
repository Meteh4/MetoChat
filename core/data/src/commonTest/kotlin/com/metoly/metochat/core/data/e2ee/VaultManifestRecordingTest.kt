@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

/**
 * What recording a name must cost, and what it must not change (AUDIT-310).
 *
 * The manifest is both an inventory for the erase path and the only row a reactive reader can watch, so
 * these cases hold two properties at once: every sealed write touches the row, and touching it never
 * disturbs its content. The shared `FakeMetadataDao` cannot demonstrate the first property — it backs rows
 * with a `MutableStateFlow`, which drops a same-value update, whereas the production DAO's `@Upsert` is a
 * write the Room invalidation tracker will report. So this test counts writes against its own fake.
 */
class VaultManifestRecordingTest {

    @Test
    fun reRecordingANameTouchesTheRowWithoutChangingItsContent() = runTest {
        val metadata = CountingMetadataDao()

        recordVaultName(metadata, OWNER, SENDER_NAME)
        val firstWrite = metadata.written.last()
        recordVaultName(metadata, OWNER, SENDER_NAME)

        assertEquals(2, metadata.writes, "a sealed write under a known name must still touch the manifest")
        assertEquals(firstWrite, metadata.written.last(), "the touch must not change the recorded bytes")
        assertEquals(listOf(SENDER_NAME), rows(metadata), "the name must appear once, not twice")
    }

    @Test
    fun newNamesAppendInRecordedOrderAndKnownNamesDoNotMove() = runTest {
        val metadata = CountingMetadataDao()
        recordVaultName(metadata, OWNER, SENDER_NAME)
        recordVaultName(metadata, OWNER, PIN_NAME)
        recordVaultName(metadata, OWNER, SENDER_NAME)

        assertEquals(listOf(SENDER_NAME, PIN_NAME), rows(metadata))
        assertEquals(3, metadata.writes)
    }

    @Test
    fun theRowStaysParsableByTheErasePath() = runTest {
        val metadata = CountingMetadataDao()
        recordVaultName(metadata, OWNER, SENDER_NAME)
        recordVaultName(metadata, OWNER, PIN_NAME)
        recordVaultName(metadata, OWNER, PIN_NAME)

        // `ManifestVaultEraser.readManifest` splits on newlines and trims; a touched row must parse to the
        // same names, or a sign-out would stop being exhaustive.
        val parsed = rows(metadata)
        assertEquals(listOf(SENDER_NAME, PIN_NAME), parsed)
        assertEquals(parsed, metadata.rows()[ManifestVaultEraser.manifestKey(OWNER)]?.lines()?.filter { it.isNotBlank() })
    }

    private fun rows(metadata: CountingMetadataDao): List<String> =
        metadata.rows()[ManifestVaultEraser.manifestKey(OWNER)]?.split('\n')
            ?.map(String::trim)?.filter(String::isNotEmpty) ?: emptyList()

    private companion object {

        const val OWNER = "owner-1"
        const val SENDER_NAME = "group-sender-key:v1:group-9:user-2:kid-3"
        const val PIN_NAME = "group-member-key:group-9:user-2"
    }
}

private class CountingMetadataDao : MetadataDao {

    var writes = 0
        private set

    private val table = LinkedHashMap<String, String>()
    val written = mutableListOf<String>()

    fun rows(): Map<String, String> = table.toMap()

    override suspend fun get(name: String): String? = table[name]

    override fun observe(name: String): Flow<String?> = flowOf(table[name])

    override fun observeByPrefix(prefix: String): Flow<List<MetadataEntity>> =
        flowOf(table.filterKeys { it.startsWith(prefix) }.map { (name, value) -> MetadataEntity(name, value) })

    override suspend fun put(entry: MetadataEntity) {
        writes += 1
        written += entry.value
        table[entry.name] = entry.value
    }

    override suspend fun delete(name: String) {
        writes += 1
        table -= name
    }
}
