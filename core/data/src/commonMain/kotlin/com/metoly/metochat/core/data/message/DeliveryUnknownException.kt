package com.metoly.metochat.core.data.message

/**
 * The MLS server call crossed the local send boundary but no definitive response was observed.
 *
 * The durable [Delivery.mlsEnvelope] is the authority for recovery. This exception is intentionally
 * mapped to [com.metoly.metochat.core.model.message.MessageError.DeliveryUnknown] rather than the
 * ordinary network retry loop, so the next user/app attempt must perform exact confirmation first.
 */
internal class DeliveryUnknownException(cause: Throwable) :
    Exception("The MLS delivery result is unknown", cause)
