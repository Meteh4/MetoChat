@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.notification

/** Read/clear pushes can arrive after a newer alert. Compare committed MLS delivery order, not
 * transaction-start timestamps. A legacy read cannot dismiss an MLS alert and an orderless MLS
 * read cannot dismiss anything; the local user opening a chat is a separate, unconditional action. */
public object NotificationReadOrder {
    public fun mayDismiss(
        postedProtocol: String?, postedOrder: Long?, readProtocol: String?, readOrder: Long?,
    ): Boolean = when (readProtocol) {
        "mls" -> postedProtocol == "mls" && postedOrder != null && readOrder != null &&
            postedOrder > 0 && readOrder >= postedOrder
        null -> postedProtocol != "mls"
        else -> false
    }

    /** Do not allow an older (or unnumbered) MLS push to replace a known newer thread. */
    public fun mayReplaceMls(previousOrder: Long?, incomingOrder: Long?): Boolean =
        previousOrder == null || incomingOrder != null && incomingOrder >= previousOrder
}
