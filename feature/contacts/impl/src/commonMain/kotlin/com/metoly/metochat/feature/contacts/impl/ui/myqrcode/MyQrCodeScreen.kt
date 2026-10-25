@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.myqrcode

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoEmptyState
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoQrCodeColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.clipboard.plainTextClipEntry
import com.metoly.metochat.core.ui.clipboard.showsSystemCopyConfirmation
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.share.rememberShareText
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.my_qr_action_copy_link
import com.metoly.metochat.feature.contacts.impl.resources.my_qr_action_share
import com.metoly.metochat.feature.contacts.impl.resources.my_qr_code_description
import com.metoly.metochat.feature.contacts.impl.resources.my_qr_copied
import com.metoly.metochat.feature.contacts.impl.resources.my_qr_loading
import com.metoly.metochat.feature.contacts.impl.resources.my_qr_subtitle
import com.metoly.metochat.feature.contacts.impl.resources.my_qr_title
import com.metoly.metochat.feature.contacts.impl.resources.my_qr_unavailable_body
import com.metoly.metochat.feature.contacts.impl.resources.my_qr_unavailable_title
import com.metoly.metochat.feature.contacts.impl.ui.component.ContactsSheetLayout
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

private const val QUIET_ZONE_MODULES = 4
private const val PANE_LOADING = 0
private const val PANE_CODE = 1
private const val PANE_UNAVAILABLE = 2

@Composable
internal fun MyQrCodeDestination(viewModel: MyQrCodeViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val haptics = rememberMetoHaptics()
    val shareText = rememberShareText()

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            is MyQrCodeEffect.CopyLink -> scope.launch {
                clipboard.setClipEntry(plainTextClipEntry(effect.link))
                if (showsSystemCopyConfirmation) {
                    haptics.success()
                } else {
                    toastState.show(getString(Res.string.my_qr_copied), MetoToastKind.Success)
                }
            }
            is MyQrCodeEffect.ShareLink -> shareText?.invoke(effect.link)
            MyQrCodeEffect.LinkUnavailable -> scope.launch {
                toastState.show(getString(Res.string.my_qr_unavailable_body), MetoToastKind.Error)
            }
        }
    }

    MyQrCodeScreen(
        state = state,
        toastState = toastState,
        canShare = shareText != null,
        onAction = viewModel::onAction,
    )
}

/**
 * A personal invite card, rather than a utility barcode dump: identity first, a camera-safe QR
 * code with its mandatory four-module quiet zone, then the exact link and its two actions.
 */
@Composable
internal fun MyQrCodeScreen(
    state: MyQrCodeUiState,
    toastState: MetoToastState,
    canShare: Boolean,
    onAction: (MyQrCodeAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pane = when {
        state.isLoading -> PANE_LOADING
        state.qr != null && state.handle != null && state.link != null -> PANE_CODE
        else -> PANE_UNAVAILABLE
    }
    ContactsSheetLayout(
        title = stringResource(Res.string.my_qr_title),
        subtitle = stringResource(Res.string.my_qr_subtitle),
        toastState = toastState,
        modifier = modifier,
    ) {
        val motion = MaterialTheme.motionScheme
        AnimatedContent(
            targetState = pane,
            modifier = Modifier.fillMaxWidth().weight(1f),
            transitionSpec = {
                (fadeIn(motion.defaultEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.96f)) togetherWith
                    (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec(), targetScale = 0.96f))
            },
            contentAlignment = Alignment.TopCenter,
            label = "myQrCodePane",
        ) { shownPane ->
            when (shownPane) {
                PANE_LOADING -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    MetoLoadingIndicator(label = stringResource(Res.string.my_qr_loading))
                }
                PANE_CODE -> state.qr?.let { qr ->
                    MyQrCodeCard(
                        qr = qr,
                        displayName = state.displayName,
                        handle = state.handle.orEmpty(),
                        link = state.link.orEmpty(),
                        canShare = canShare,
                        onCopy = { onAction(MyQrCodeAction.CopyLinkClicked) },
                        onShare = { onAction(MyQrCodeAction.ShareLinkClicked) },
                        modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = MetoSpacing.xxxl),
                    )
                }
                else -> MetoEmptyState(
                    icon = MetoIcons.QrCode,
                    title = stringResource(Res.string.my_qr_unavailable_title),
                    body = stringResource(Res.string.my_qr_unavailable_body),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(top = MetoSpacing.xxl, bottom = MetoSpacing.xxxl),
                )
            }
        }
    }
}

@Composable
private fun MyQrCodeCard(
    qr: QrCodeUi,
    displayName: String?,
    handle: String,
    link: String,
    canShare: Boolean,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.lg),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (!displayName.isNullOrBlank()) {
                Text(text = displayName, style = MaterialTheme.typography.titleMedium)
            }
            Text(
                text = handle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Surface(
            // A machine-readable quiet zone is square and opaque; never clip it to the app's card shape.
            shape = RectangleShape,
            color = MetoQrCodeColors.Background,
            shadowElevation = MetoSpacing.xs,
        ) {
            QrCodeImage(
                qr = qr,
                description = stringResource(Res.string.my_qr_code_description, handle),
                modifier = Modifier
                    .widthIn(max = MetoSpacing.qrCodeSize)
                    .fillMaxWidth()
                    .aspectRatio(1f),
            )
        }
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.widthIn(max = MetoSpacing.formMaxWidth).fillMaxWidth(),
        ) {
            Text(
                text = link,
                modifier = Modifier.padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.md),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        MetoPrimaryButton(
            text = stringResource(Res.string.my_qr_action_copy_link),
            onClick = onCopy,
            icon = { Icon(painterResource(MetoIcons.ContentCopy), contentDescription = null) },
        )
        if (canShare) {
            MetoSecondaryButton(
                text = stringResource(Res.string.my_qr_action_share),
                onClick = onShare,
                icon = { Icon(painterResource(MetoIcons.Share), contentDescription = null) },
            )
        }
    }
}

/** Draws a QR symbol with an opaque four-module quiet zone; theme and glass never tint the code. */
@Composable
private fun QrCodeImage(qr: QrCodeUi, description: String, modifier: Modifier = Modifier) {
    Canvas(
        modifier = modifier.semantics { contentDescription = description },
    ) {
        drawRect(MetoQrCodeColors.Background)
        val canvasSize = size.minDimension.toInt()
        val layout = qrCodePixelLayout(
            canvasSize = canvasSize,
            matrixSize = qr.size,
            quietZoneModules = QUIET_ZONE_MODULES,
        ) ?: return@Canvas
        // Keep every edge on an integer physical pixel. The Canvas is square in production, while
        // these insets also keep the symbol centred if a test or preview gives it unequal sides.
        val horizontalInset = (size.width.toInt() - canvasSize) / 2
        val verticalInset = (size.height.toInt() - canvasSize) / 2
        val moduleSize = layout.moduleSize.toFloat()
        for (index in qr.darkModules) {
            val x = index % qr.size
            val y = index / qr.size
            drawRect(
                color = MetoQrCodeColors.Foreground,
                topLeft = Offset(
                    x = (horizontalInset + layout.moduleOffset(x)).toFloat(),
                    y = (verticalInset + layout.moduleOffset(y)).toFloat(),
                ),
                size = Size(moduleSize, moduleSize),
            )
        }
    }
}
