@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Only the production decoder may interpret the relay's transition flag. */
internal class MlsConversationStateDtoTest {
    private val row = """{"enabled":true,"group_id":"group","epoch":1,"membership_revision":3,"roster":[],"transition_pending":false}"""
    private fun decode(page: String) = decodeMlsConversationStatePage(SupabaseJson.parseToJsonElement(page))

    @Test
    fun explicitBooleanControlsStateAndAnEmptyPageIsNotAnEnabledGroup() {
        assertEquals(false, decode("[$row]")?.transitionPending)
        assertEquals(true, decode("[${row.replace("false", "true")}]")?.transitionPending)
        assertNull(decode("[]"))
    }

    @Test
    fun oldRelayMissingNullOrStringFlagCannotClaimStableRoster() {
        for (bad in listOf(
            row.replace(",\"transition_pending\":false", ""),
            row.replace("\"transition_pending\":false", "\"transition_pending\":null"),
            row.replace("\"transition_pending\":false", "\"transition_pending\":\"false\""),
            row.replace("\"roster\":[]", "\"roster\":null"),
            row.replace(",\"roster\":[]", ""),
        )) {
            assertFailsWith<IllegalStateException> { decode("[$bad]") }
        }
        assertFailsWith<IllegalStateException> { decode(row) }
        assertFailsWith<IllegalStateException> { decode("[$row,$row]") }
    }
}
