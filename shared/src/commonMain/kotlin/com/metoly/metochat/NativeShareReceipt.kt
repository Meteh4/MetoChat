package com.metoly.metochat

/** Native receipt and (on cancellation only) staged-copy cleanup. Uploads may outlive this chooser. */
internal expect fun discardNativeShare(id: String, files: List<com.metoly.metochat.core.model.media.LocalFile>, deleteFiles: Boolean)
internal expect fun wasNativeShareHandled(id: String): Boolean

/** Android persists pending shares; iOS/Desktop already write their own native receipts. */
internal expect fun persistNativeShare(share: IncomingShare)
internal expect fun readNativeShares(): List<String>
internal expect fun canReadNativeFile(file: com.metoly.metochat.core.model.media.LocalFile): Boolean
