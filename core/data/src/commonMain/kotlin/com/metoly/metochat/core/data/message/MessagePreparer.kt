@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.media.AudioInspector
import com.metoly.metochat.core.data.media.EncoderUnavailableException
import com.metoly.metochat.core.data.media.ImageCompressor
import com.metoly.metochat.core.data.media.ImageDimensions
import com.metoly.metochat.core.data.media.ImageSize
import com.metoly.metochat.core.data.media.InsufficientSpaceException
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.media.MimeTypes
import com.metoly.metochat.core.data.media.NoVideoTranscoder
import com.metoly.metochat.core.data.media.VideoDetails
import com.metoly.metochat.core.data.media.VideoInspector
import com.metoly.metochat.core.data.media.VideoTranscoder
import com.metoly.metochat.core.domain.media.video.VideoCompressionPolicy
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.RecordedAudio
import com.metoly.metochat.core.model.media.VideoEdits
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.AudioFileAttachment
import com.metoly.metochat.core.model.message.DocumentAttachment
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessagePoll
import com.metoly.metochat.core.model.message.MessagePollOption
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.VideoAttachment
import com.metoly.metochat.core.model.sticker.StickerFormats
import com.metoly.metochat.core.network.message.dto.CreatePollRequestDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import com.metoly.metochat.core.network.message.dto.NewAttachmentDto
import com.metoly.metochat.core.network.message.dto.NewLocationDto
import com.metoly.metochat.core.network.message.dto.SendMessageRequestDto
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Turns a [MessageDraft] into a [DeliveryPlan]:
 *
 * - **Photos** are re-encoded ([ImageCompressor]): oriented, at most
 *   [MessageLimits.MAX_IMAGE_DIMENSION] px (or [MessageLimits.MAX_HD_IMAGE_DIMENSION] px, less
 *   compressed, in [MediaQuality.High]), without metadata. GIFs are sent as they are (animation).
 * - **Videos** go out trimmed, muted and reduced as the sender chose ([VideoTranscoder], ADR 0028)
 *   where the platform can, as recorded elsewhere; with a JPEG thumbnail, size and duration of
 *   what is sent ([VideoInspector]).
 * - **Documents** and **voice notes** are sent as they are.
 * - **Audio files** are sent as they are, with their name and length ([AudioInspector]).
 *
 * Every file to upload ends up in the message's work directory (persistent, see
 * [LocalFileStore.outboxDirectory]): picked videos, audio files and documents are copied, the voice recording is
 * moved there. A message waiting for a connection therefore still has its files after an app
 * restart, when access to the picked originals (Android `content://` grants) may be gone.
 *
 * Storage object names are built from the message's folder and an index only
 * (`<conversation>/<sender>/<client id>/<index>.<ext>`), so they never contain user input.
 */
internal class MessagePreparer(
    private val files: LocalFileStore,
    private val imageCompressor: ImageCompressor,
    private val videoInspector: VideoInspector,
    private val audioInspector: AudioInspector,
    private val ioDispatcher: CoroutineDispatcher,
    private val videoTranscoder: VideoTranscoder = NoVideoTranscoder,
) {

    private val log = Logger.withTag("MessagePreparer")

    /** One machine: two videos sent at once are prepared one after the other (ADR 0043 §3). */
    private val transcodePermits = Semaphore(MAX_CONCURRENT_PREPARATIONS)

    /**
     * The plan of a draft without files, built without suspending (so text messages keep their
     * send order); `null` when the draft has files and needs [prepare].
     */
    fun planWithoutFiles(draft: MessageDraft): DeliveryPlan? = when (draft) {
        is MessageDraft.Text -> DeliveryPlan(
            content = MessageContent.Text(draft.text),
            uploads = emptyList(),
            request = SendMessageRequestDto(
                kind = MessageKindDto.TEXT,
                body = draft.text,
                mentions = draft.mentions.map { it.value },
            ),
        )
        is MessageDraft.Location -> DeliveryPlan(
            content = MessageContent.Location(draft.point, draft.label),
            uploads = emptyList(),
            request = SendMessageRequestDto(
                kind = MessageKindDto.LOCATION,
                location = NewLocationDto(draft.point.latitude, draft.point.longitude, draft.label),
            ),
        )
        is MessageDraft.BundledSticker -> DeliveryPlan(
            content = MessageContent.Sticker(StickerArt.Bundled(draft.id)),
            uploads = emptyList(),
            request = SendMessageRequestDto(kind = MessageKindDto.STICKER, body = draft.id),
        )
        is MessageDraft.Poll -> DeliveryPlan(
            content = pollContent(draft),
            uploads = emptyList(),
            request = SendMessageRequestDto(kind = MessageKindDto.POLL, body = draft.question),
            poll = CreatePollRequestDto(question = draft.question, options = draft.options, multiple = draft.multiple),
        )
        is MessageDraft.Images, is MessageDraft.Video, is MessageDraft.Document, is MessageDraft.AudioFile,
        is MessageDraft.VoiceNote, is MessageDraft.UploadedSticker,
        -> null
    }

    /** What the sender sees while the draft is prepared: the picked files, without details yet. */
    fun previewContent(draft: MessageDraft): MessageContent = when (draft) {
        is MessageDraft.Text -> MessageContent.Text(draft.text)
        is MessageDraft.Location -> MessageContent.Location(draft.point, draft.label)
        is MessageDraft.Images -> {
            val images = draft.files.map { ImageAttachment(MediaSource.Local(it.uri), sizeBytes = it.sizeBytes) }
            if (images.size == 1) MessageContent.Image(images.single(), draft.caption) else MessageContent.MultiImage(images, draft.caption)
        }
        is MessageDraft.Video -> MessageContent.Video(
            VideoAttachment(MediaSource.Local(draft.file.uri), sizeBytes = draft.file.sizeBytes, mimeType = draft.file.mimeType),
            draft.caption,
        )
        is MessageDraft.Document -> MessageContent.Document(draft.file.toDocument(), draft.caption)
        is MessageDraft.AudioFile -> MessageContent.AudioFile(draft.file.toAudioFile(), draft.caption)
        is MessageDraft.VoiceNote -> MessageContent.Audio(draft.recording.toAudio())
        is MessageDraft.UploadedSticker -> MessageContent.Sticker(
            StickerArt.Uploaded(ImageAttachment(MediaSource.Local(draft.file.uri), sizeBytes = draft.file.sizeBytes)),
        )
        is MessageDraft.BundledSticker -> MessageContent.Sticker(StickerArt.Bundled(draft.id))
        is MessageDraft.Poll -> pollContent(draft)
    }

    /**
     * Prepares the files of [draft] in [workDirectory] for upload into the Storage folder
     * [remoteFolder] (`<conversation>/<sender>/<client id>`). [onProgress] is told 0..1 of work
     * that takes a while (a video transcoded), from any thread.
     *
     * @throws MessagePreparationException when a file cannot be read or is not what it claims to be.
     */
    suspend fun prepare(
        draft: MessageDraft,
        remoteFolder: String,
        workDirectory: String,
        onProgress: (Float) -> Unit = {},
    ): DeliveryPlan {
        planWithoutFiles(draft)?.let { return it }
        return withContext(ioDispatcher) {
            when (draft) {
                is MessageDraft.Images -> prepareImages(draft, remoteFolder, workDirectory)
                is MessageDraft.Video -> prepareVideo(draft, remoteFolder, workDirectory, onProgress)
                is MessageDraft.Document -> prepareDocument(draft, remoteFolder, workDirectory)
                is MessageDraft.AudioFile -> prepareAudioFile(draft, remoteFolder, workDirectory)
                is MessageDraft.VoiceNote -> prepareVoiceNote(draft, remoteFolder, workDirectory)
                is MessageDraft.UploadedSticker -> prepareSticker(draft, remoteFolder, workDirectory)
                is MessageDraft.Text, is MessageDraft.Location, is MessageDraft.BundledSticker, is MessageDraft.Poll ->
                    error("Handled by planWithoutFiles")
            }
        }
    }

    private suspend fun prepareImages(draft: MessageDraft.Images, remoteFolder: String, workDirectory: String): DeliveryPlan {
        val prepared = draft.files.mapIndexed { index, file ->
            prepareImage(index, file, draft.qualityOf(file), remoteFolder, workDirectory)
        }
        val images = prepared.map { it.attachment }
        val request = SendMessageRequestDto(
            kind = if (images.size == 1) MessageKindDto.IMAGE else MessageKindDto.MULTI_IMAGE,
            body = draft.caption,
            attachments = prepared.map { NewAttachmentDto(path = it.upload.remotePath, width = it.size?.width, height = it.size?.height) },
        )
        return DeliveryPlan(
            content = if (images.size == 1) MessageContent.Image(images.single(), draft.caption) else MessageContent.MultiImage(images, draft.caption),
            uploads = prepared.map { it.upload },
            request = request,
            scratchFiles = listOf(workDirectory),
        )
    }

    private class PreparedImage(val upload: PendingUpload, val attachment: ImageAttachment, val size: ImageSize?)

    private suspend fun prepareImage(
        index: Int,
        file: LocalFile,
        quality: MediaQuality,
        remoteFolder: String,
        workDirectory: String,
    ): PreparedImage {
        val original = readOrThrow(file)
        val originalType = MimeTypes.of(file.mimeType, file.name)
        val isGif = originalType == MimeTypes.GIF
        val keepTransparency = originalType == MimeTypes.PNG

        val (bytes, contentType, extension) = if (isGif) {
            Triple(original, MimeTypes.GIF, "gif")
        } else {
            val (maxDimension, jpegQuality) = when (quality) {
                MediaQuality.Standard -> MessageLimits.MAX_IMAGE_DIMENSION to JPEG_QUALITY
                MediaQuality.High -> MessageLimits.MAX_HD_IMAGE_DIMENSION to HD_JPEG_QUALITY
            }
            val compressed = suspendRunCatching {
                imageCompressor.compress(original, keepTransparency, maxDimension, jpegQuality)
            }.getOrElse { error ->
                log.w(error) { "A photo could not be decoded" }
                throw MessagePreparationException(MessageError.UnsupportedFile, error)
            }
            if (keepTransparency) Triple(compressed, MimeTypes.PNG, "png") else Triple(compressed, MimeTypes.JPEG, "jpg")
        }
        if (bytes.size > MessageLimits.MAX_FILE_BYTES) throw MessagePreparationException(MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES))

        val name = "$index.$extension"
        val localPath = files.write(workDirectory, name, bytes)
        val size = ImageDimensions.read(bytes)
        val upload = PendingUpload(localPath, "$remoteFolder/$name", contentType, bytes.size.toLong())
        val attachment = ImageAttachment(
            source = MediaSource.Local(localPath),
            width = size?.width,
            height = size?.height,
            sizeBytes = upload.sizeBytes,
            mimeType = contentType,
        )
        return PreparedImage(upload, attachment, size)
    }

    /** Copies a library sticker byte-for-byte so WebP transparency and animation are preserved. */
    private suspend fun prepareSticker(
        draft: MessageDraft.UploadedSticker,
        remoteFolder: String,
        workDirectory: String,
    ): DeliveryPlan {
        val file = draft.file
        val bytes = readOrThrow(file)
        val contentType = MimeTypes.of(file.mimeType, file.name)
            ?.takeIf { it in STICKER_TYPES }
            ?: throw MessagePreparationException(MessageError.UnsupportedFile)
        val extension = MimeTypes.safeExtension(file.name, fallback = contentType.substringAfter('/'))
        val name = "0.$extension"
        val localPath = files.write(workDirectory, name, bytes)
        val size = ImageDimensions.read(bytes)
        val upload = PendingUpload(localPath, "$remoteFolder/$name", contentType, bytes.size.toLong())
        val image = ImageAttachment(
            source = MediaSource.Local(localPath),
            width = size?.width,
            height = size?.height,
            sizeBytes = bytes.size.toLong(),
            mimeType = contentType,
        )
        val request = SendMessageRequestDto(
            kind = MessageKindDto.STICKER,
            attachments = listOf(NewAttachmentDto(path = upload.remotePath, width = size?.width, height = size?.height)),
        )
        return DeliveryPlan(
            content = MessageContent.Sticker(StickerArt.Uploaded(image)),
            uploads = listOf(upload),
            request = request,
            scratchFiles = listOf(workDirectory),
        )
    }

    private suspend fun prepareVideo(
        draft: MessageDraft.Video,
        remoteFolder: String,
        workDirectory: String,
        onProgress: (Float) -> Unit,
    ): DeliveryPlan {
        val sent = sendableVideo(draft, workDirectory, onProgress)
        val (videoPath, contentType, sizeBytes, details) = sent
        val videoName = videoPath.substringAfterLast('/')
        val uploads = mutableListOf(PendingUpload(videoPath, "$remoteFolder/$videoName", contentType, sizeBytes))
        var thumbnailPath: String? = null
        var thumbnailLocal: String? = null
        details.thumbnailJpeg?.let { jpeg ->
            val local = files.write(workDirectory, THUMBNAIL_NAME, jpeg)
            thumbnailLocal = local
            thumbnailPath = "$remoteFolder/$THUMBNAIL_NAME"
            uploads += PendingUpload(local, "$remoteFolder/$THUMBNAIL_NAME", MimeTypes.JPEG, jpeg.size.toLong())
        }
        val video = VideoAttachment(
            source = MediaSource.Local(videoPath),
            thumbnail = thumbnailLocal?.let { MediaSource.Local(it) },
            width = details.width,
            height = details.height,
            durationMillis = details.durationMillis,
            sizeBytes = sizeBytes,
            mimeType = contentType,
        )
        val request = SendMessageRequestDto(
            kind = MessageKindDto.VIDEO,
            body = draft.caption,
            attachments = listOf(
                NewAttachmentDto(
                    path = uploads.first().remotePath,
                    width = details.width,
                    height = details.height,
                    durationMs = details.durationMillis,
                    thumbnailPath = thumbnailPath,
                ),
            ),
        )
        return DeliveryPlan(MessageContent.Video(video, draft.caption), uploads, request, scratchFiles = listOf(workDirectory))
    }

    /** The video file as it is sent: its path in the work directory, type, size and details. */
    private data class SendableVideo(
        val path: String,
        val contentType: String,
        val sizeBytes: Long,
        val details: VideoDetails,
    )

    /**
     * Transcodes the picked video into the work directory when the platform can and the draft
     * asks for it — a trim, no sound, or a picture over its quality level
     * ([VideoCompressionPolicy]) — and copies it as it is otherwise. The details (size, length,
     * thumbnail) are those of the file that is sent, so a trimmed video's thumbnail is its first
     * kept frame.
     */
    private suspend fun sendableVideo(
        draft: MessageDraft.Video,
        workDirectory: String,
        onProgress: (Float) -> Unit,
    ): SendableVideo {
        val file = draft.file
        val sourceBytes = sizeOrThrow(file, maxBytes = MessageLimits.MAX_VIDEO_SOURCE_BYTES)
        val source = inspectVideo(file.uri)
        val edits = draft.edits
        val overLimit = sourceBytes > MessageLimits.MAX_FILE_BYTES
        // Only a re-encode makes a file smaller, and an HDR picture is never re-encoded: an 8-bit
        // copy of it is worse than a large one (ADR 0043 §3).
        val reducible = videoTranscoder.isSupported && !source.isHdr
        val reductionWanted = overLimit || VideoCompressionPolicy.needsReencoding(
            shortSide = source.shortSide,
            bitsPerSecond = VideoCompressionPolicy.bitsPerSecond(sourceBytes, source.durationMillis),
            quality = edits.quality,
        )
        val reencode = reducible && reductionWanted
        if (!videoTranscoder.isSupported || (!reencode && edits.isIdentity)) {
            return pickedVideo(file, sourceBytes, source, workDirectory, reducible = reducible)
        }
        val path = files.child(workDirectory, TRANSCODED_VIDEO_NAME)
        files.createDirectory(workDirectory)
        var reduced = reencode
        var sizeBytes = transcodeInto(file, sourceBytes, edits, path, reduced, onProgress)
            ?: return pickedVideo(file, sourceBytes, source, workDirectory, reducible = reducible)
        if (sizeBytes > MessageLimits.MAX_FILE_BYTES && !reduced && reducible) {
            // A stream copy cannot shrink a file: reduce it after all, once (ADR 0043 §3).
            log.i { "A copy is still over the file limit; reducing it instead" }
            suspendRunCatching { files.delete(path) }
            reduced = true
            sizeBytes = transcodeInto(file, sourceBytes, edits, path, reduced = true, onProgress = onProgress)
                ?: return pickedVideo(file, sourceBytes, source, workDirectory, reducible = reducible)
        }
        if (sizeBytes > MessageLimits.MAX_FILE_BYTES) {
            suspendRunCatching { files.delete(path) }
            throw MessagePreparationException(
                if (reducible) {
                    // It was reduced as far as this device goes and still does not fit.
                    MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES)
                } else {
                    MessageError.VideoTooLargeAsPicked(MessageLimits.MAX_FILE_BYTES)
                },
            )
        }
        return SendableVideo(path, DEFAULT_VIDEO_TYPE, sizeBytes, inspectVideo(path))
    }

    /**
     * Runs the transcoder into [path] and answers the size it wrote; `null` when the tools could
     * not do it but an untouched video within the file limit can still go as picked. A full disk
     * and a build without H.264 have words of their own, so a sender is never told "unreadable"
     * for something the app can explain (ADR 0043 §3).
     */
    private suspend fun transcodeInto(
        file: LocalFile,
        sourceBytes: Long,
        edits: VideoEdits,
        path: String,
        reduced: Boolean,
        onProgress: (Float) -> Unit,
    ): Long? {
        val outcome = transcodePermits.withPermit {
            suspendRunCatching { videoTranscoder.transcode(file.uri, edits, reduced, path, onProgress) }
        }
        outcome.onFailure { error ->
            log.w(error) { "Transcoding a video failed" }
            suspendRunCatching { files.delete(path) }
        }
        val error = outcome.exceptionOrNull()
        if (error != null) {
            val untouchedFits = edits.isIdentity && sourceBytes <= MessageLimits.MAX_FILE_BYTES
            when {
                error is InsufficientSpaceException -> throw MessagePreparationException(MessageError.StorageFull, error)
                error is EncoderUnavailableException && !untouchedFits ->
                    throw MessagePreparationException(MessageError.VideoTooLargeAsPicked(MessageLimits.MAX_FILE_BYTES), error)
                untouchedFits -> return null
                else -> throw MessagePreparationException(MessageError.FileUnreadable, error)
            }
        }
        val sizeBytes = runCatching { files.size(path) }.getOrDefault(0L)
        if (sizeBytes <= 0L) throw MessagePreparationException(MessageError.FileUnreadable)
        return sizeBytes
    }

    /** The picked video copied as it is, within the file limit. */
    private suspend fun pickedVideo(
        file: LocalFile,
        sourceBytes: Long,
        details: VideoDetails,
        workDirectory: String,
        reducible: Boolean,
    ): SendableVideo {
        if (sourceBytes > MessageLimits.MAX_FILE_BYTES) {
            // Nothing here could reduce it: the sender is told that, not just that a file is large.
            throw MessagePreparationException(
                if (reducible) {
                    MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES)
                } else {
                    MessageError.VideoTooLargeAsPicked(MessageLimits.MAX_FILE_BYTES)
                },
            )
        }
        val contentType = MimeTypes.of(file.mimeType, file.name)?.takeIf { it.startsWith("video/") }
        val name = "0.${MimeTypes.safeExtension(file.name, fallback = "mp4")}"
        return SendableVideo(keepCopy(file.uri, workDirectory, name), contentType ?: DEFAULT_VIDEO_TYPE, sourceBytes, details)
    }

    private suspend fun inspectVideo(uri: String): VideoDetails = suspendRunCatching { videoInspector.inspect(uri) }
        .onFailure { log.w(it) { "Reading video details failed" } }
        .getOrDefault(VideoDetails())

    private suspend fun prepareDocument(draft: MessageDraft.Document, remoteFolder: String, workDirectory: String): DeliveryPlan {
        val file = draft.file
        val sizeBytes = sizeOrThrow(file)
        val contentType = MimeTypes.of(file.mimeType, file.name)
            ?.takeIf { type -> STORABLE_TYPES.any { type.startsWith(it) } }
            ?: MimeTypes.OCTET_STREAM
        val name = "0.${MimeTypes.safeExtension(file.name, fallback = "bin")}"
        val localPath = keepCopy(file.uri, workDirectory, name)
        val upload = PendingUpload(localPath, "$remoteFolder/$name", contentType, sizeBytes)
        val document = file.toDocument().copy(source = MediaSource.Local(localPath), sizeBytes = sizeBytes, mimeType = contentType)
        val request = SendMessageRequestDto(
            kind = MessageKindDto.DOCUMENT,
            body = draft.caption,
            attachments = listOf(NewAttachmentDto(path = upload.remotePath, fileName = document.fileName)),
        )
        return DeliveryPlan(MessageContent.Document(document, draft.caption), listOf(upload), request, scratchFiles = listOf(workDirectory))
    }

    private suspend fun prepareAudioFile(draft: MessageDraft.AudioFile, remoteFolder: String, workDirectory: String): DeliveryPlan {
        val file = draft.file
        val sizeBytes = sizeOrThrow(file)
        // Platforms report some audio types oddly (`application/ogg`): the name decides then.
        val contentType = MimeTypes.of(file.mimeType, file.name)?.takeIf { it.startsWith("audio/") }
            ?: MimeTypes.guess(file.name)?.takeIf { it.startsWith("audio/") }
            ?: DEFAULT_AUDIO_FILE_TYPE
        val name = "0.${MimeTypes.safeExtension(file.name, fallback = "mp3")}"
        val localPath = keepCopy(file.uri, workDirectory, name)
        // Read from the app's own copy: picked URIs may no longer be readable (iOS security scope).
        val durationMillis = suspendRunCatching { audioInspector.durationMillis(localPath) }
            .onFailure { log.w(it) { "Reading the audio length failed" } }
            .getOrNull()
            ?.takeIf { it > 0 }
        val upload = PendingUpload(localPath, "$remoteFolder/$name", contentType, sizeBytes)
        val audio = file.toAudioFile().copy(
            source = MediaSource.Local(localPath),
            durationMillis = durationMillis,
            sizeBytes = sizeBytes,
            mimeType = contentType,
        )
        val request = SendMessageRequestDto(
            kind = MessageKindDto.AUDIO_FILE,
            body = draft.caption,
            attachments = listOf(NewAttachmentDto(path = upload.remotePath, fileName = audio.fileName, durationMs = durationMillis)),
        )
        return DeliveryPlan(MessageContent.AudioFile(audio, draft.caption), listOf(upload), request, scratchFiles = listOf(workDirectory))
    }

    private suspend fun prepareVoiceNote(draft: MessageDraft.VoiceNote, remoteFolder: String, workDirectory: String): DeliveryPlan {
        val recording = draft.recording
        val sizeBytes = sizeOrThrow(recording.file)
        val contentType = MimeTypes.of(recording.file.mimeType, recording.file.name)
            ?.takeIf { it.startsWith("audio/") } ?: DEFAULT_AUDIO_TYPE
        val name = "0.${MimeTypes.safeExtension(recording.file.name, fallback = "m4a")}"
        val localPath = keepRecording(recording.file.uri, workDirectory, name)
        val upload = PendingUpload(localPath, "$remoteFolder/$name", contentType, sizeBytes)
        val request = SendMessageRequestDto(
            kind = MessageKindDto.AUDIO,
            attachments = listOf(
                NewAttachmentDto(path = upload.remotePath, durationMs = recording.durationMillis, waveform = recording.waveform),
            ),
        )
        return DeliveryPlan(
            content = MessageContent.Audio(
                recording.toAudio().copy(source = MediaSource.Local(localPath), sizeBytes = sizeBytes, mimeType = contentType),
            ),
            uploads = listOf(upload),
            request = request,
            scratchFiles = listOf(workDirectory),
        )
    }

    /** Copies a picked file into the work directory; the copy is what gets uploaded. */
    private suspend fun keepCopy(uri: String, workDirectory: String, name: String): String {
        val path = files.child(workDirectory, name)
        suspendRunCatching { files.copy(uri, path) }.getOrElse { error ->
            log.w(error) { "A picked file could not be copied" }
            files.delete(path)
            throw MessagePreparationException(MessageError.FileUnreadable, error)
        }
        return path
    }

    /** Moves the recording (it belongs to the app, not to the user's files) into the work directory. */
    private suspend fun keepRecording(uri: String, workDirectory: String, name: String): String {
        val path = files.child(workDirectory, name)
        files.createDirectory(workDirectory)
        val moved = suspendRunCatching { files.move(uri, path) }
            .onFailure { log.w(it) { "Moving the recording failed; copying it" } }
            .isSuccess
        if (!moved) {
            keepCopy(uri, workDirectory, name)
            suspendRunCatching { files.delete(uri) }
        }
        return path
    }

    private suspend fun readOrThrow(file: LocalFile): ByteArray {
        val bytes = suspendRunCatching { files.readBytes(file.uri) }.getOrElse { error ->
            log.w(error) { "A picked file could not be read" }
            throw MessagePreparationException(MessageError.FileUnreadable, error)
        }
        if (bytes.isEmpty()) throw MessagePreparationException(MessageError.FileUnreadable)
        if (bytes.size > MessageLimits.MAX_FILE_BYTES) throw MessagePreparationException(MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES))
        return bytes
    }

    /** The current size (the file may have changed since it was picked), at most [maxBytes]. */
    private fun sizeOrThrow(file: LocalFile, maxBytes: Long = MessageLimits.MAX_FILE_BYTES): Long {
        val size = runCatching { files.size(file.uri) }.getOrElse { error ->
            log.w(error) { "A picked file could not be read" }
            throw MessagePreparationException(MessageError.FileUnreadable, error)
        }
        return when {
            size <= 0 -> throw MessagePreparationException(MessageError.FileUnreadable)
            size > maxBytes -> throw MessagePreparationException(MessageError.FileTooLarge(maxBytes))
            else -> size
        }
    }

    private fun LocalFile.toDocument(): DocumentAttachment =
        DocumentAttachment(MediaSource.Local(uri), fileName = name, sizeBytes = sizeBytes, mimeType = mimeType)

    private fun LocalFile.toAudioFile(): AudioFileAttachment =
        AudioFileAttachment(MediaSource.Local(uri), fileName = name, sizeBytes = sizeBytes, mimeType = mimeType)

    private fun RecordedAudio.toAudio(): AudioAttachment = AudioAttachment(
        source = MediaSource.Local(file.uri),
        durationMillis = durationMillis,
        waveform = waveform,
        sizeBytes = file.sizeBytes,
        mimeType = file.mimeType,
    )

    private companion object {

        /** How many videos one machine prepares at the same time (ADR 0043 §3). */
        const val MAX_CONCURRENT_PREPARATIONS = 2

        const val JPEG_QUALITY = 82
        const val HD_JPEG_QUALITY = 92
        const val THUMBNAIL_NAME = "0_thumb.jpg"
        const val DEFAULT_VIDEO_TYPE = "video/mp4"

        /** A transcoded video is always MP4 (`VideoTranscoder`). */
        const val TRANSCODED_VIDEO_NAME = "0.mp4"
        const val DEFAULT_AUDIO_TYPE = "audio/mp4"
        const val DEFAULT_AUDIO_FILE_TYPE = "audio/mpeg"

        /** Types accepted by the `chat-media` bucket; documents of other types go as binary files. */
        val STORABLE_TYPES = listOf("image/", "video/", "audio/", "application/", "text/")
        val STICKER_TYPES = StickerFormats.MIME_TYPES
    }
}

/** A poll as the sender sees it until the stored copy arrives: its options have no ids or votes yet. */
private fun pollContent(draft: MessageDraft.Poll): MessageContent.Poll = MessageContent.Poll(
    MessagePoll(
        question = draft.question,
        multiple = draft.multiple,
        options = draft.options.mapIndexed { index, text -> MessagePollOption(id = "pending-$index", text = text) },
    ),
)
