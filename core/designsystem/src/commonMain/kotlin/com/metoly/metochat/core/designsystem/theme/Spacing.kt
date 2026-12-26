@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Spacing and shared component dimensions. Use these tokens instead of hard-coded values. */
public object MetoSpacing {
    public val xxs: Dp = 2.dp
    public val xs: Dp = 4.dp
    public val sm: Dp = 8.dp
    public val md: Dp = 12.dp
    public val lg: Dp = 16.dp
    public val xl: Dp = 24.dp
    public val xxl: Dp = 32.dp
    public val xxxl: Dp = 48.dp

    /** Minimum interactive target required for accessible touch input. */
    public val touchTarget: Dp = xxxl

    /** Diameter of a prominent floating action button. */
    public val floatingActionButtonSize: Dp = 56.dp

    /** Visual diameter of the circular checkbox; its interactive target stays [touchTarget]. */
    public val checkboxSize: Dp = 24.dp

    /** Visual diameter of the circular radio button; its interactive target stays [touchTarget]. */
    public val radioButtonSize: Dp = 24.dp

    /** The box the loading indicator morphs inside; a shallow shape breathes smaller within it. */
    public val loadingIndicatorSize: Dp = 96.dp

    /** Visual size of the glass toggle's pill track; its interactive target stays [touchTarget]. */
    public val glassToggleTrackWidth: Dp = 64.dp
    public val glassToggleTrackHeight: Dp = 36.dp

    /**
     * Visual height of the slider's pill track — Material's slider track height, so a slider takes
     * the room screens were laid out for; its interactive target stays [touchTarget].
     */
    public val sliderTrackHeight: Dp = lg

    /** Visual height of the range slider when framing a media strip (e.g. video trim frames). */
    public val trimStripHeight: Dp = floatingActionButtonSize

    /** Width of each capsule handle on a media-strip range slider. */
    public val trimHandleWidth: Dp = lg

    /** Shared width for media, audio-file and poll message content; parent constraints may reduce it. */
    public val messageMediaWidth: Dp = 280.dp

    /** Default height of a location card inside a message. */
    public val messageMapPreviewHeight: Dp = 150.dp

    /** Fixed hero image height for a landscape unfurled link preview card inside a message bubble (ADR 0045). */
    public val messageLinkPreviewImageHeight: Dp = 140.dp

    /** Compact square thumbnail size for 1:1 / portrait link preview cards inside a message bubble (ADR 0045). */
    public val messageLinkPreviewThumbnailSize: Dp = 60.dp

    /** Compact square thumbnail size for a live link preview bar above the composer (ADR 0045). */
    public val composerLinkPreviewThumbSize: Dp = 52.dp

    /** Heights of the large and compact photo tiles in a message album. */
    public val messageAlbumTallTileHeight: Dp = 160.dp
    public val messageAlbumShortTileHeight: Dp = 120.dp

    /** Size of a sticker sent as a message. */
    public val messageStickerSize: Dp = 140.dp

    /** Diameter of the profile photo the user edits on their own profile (1.5 × the 96dp header avatar). */
    public val editableAvatarSize: Dp = 144.dp

    /** Visual diameter of the glass edit button on the editable avatar; its target stays [touchTarget]. */
    public val avatarEditButtonSize: Dp = 40.dp

    /** Max content width for forms on tablets / desktop. */
    public val formMaxWidth: Dp = 480.dp

    /** Side of the invite QR code on the "My code" sheet (ADR 0047). */
    public val qrCodeSize: Dp = 280.dp

    /** Minimum height of primary actions (accessibility: >= 48dp touch target). */
    public val buttonHeight: Dp = 52.dp
}
