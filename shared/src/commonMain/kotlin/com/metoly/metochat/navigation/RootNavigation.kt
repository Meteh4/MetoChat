@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.navigation

import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.metoly.metochat.DeepLinkRoutes
import com.metoly.metochat.IncomingShareInbox
import com.metoly.metochat.feature.chat.api.ChatRoute
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.feature.chat.impl.ui.ExternalChatShare
import com.metoly.metochat.app.AppViewModel
import com.metoly.metochat.app.RootState
import com.metoly.metochat.core.designsystem.component.MetoGlassSheet
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoOverlayBackdropState
import com.metoly.metochat.core.designsystem.decoration.MetoStarBackdrop
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.keyboard.LocalMetoKeyboardDismissal
import com.metoly.metochat.core.designsystem.keyboard.metoKeyboardDismissOnTapOutside
import com.metoly.metochat.core.designsystem.motion.LocalMetoSharedTransition
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.LocalNavEntryProvider
import com.metoly.metochat.core.navigation.Navigator
import com.metoly.metochat.core.ui.keyboard.hasSystemKeyboardDismissal
import org.koin.compose.getKoin

/**
 * One Navigation 3 graph (auth or main). Destinations are contributed by feature modules via
 * [EntryProviderInstaller]; the shell never references feature screens directly.
 */
@Composable
internal fun RootNavigation(root: RootState, appViewModel: AppViewModel) {
    val koin = getKoin()
    val installers = remember(koin) { koin.getAll<EntryProviderInstaller>() }

    val graphOwner = remember(root) { appViewModel.graphViewModelStoreOwner(root) }
    DisposableEffect(root) {
        onDispose { appViewModel.onGraphDisposed(root) }
    }

    val backStack = rememberNavBackStack(NavSavedStateConfiguration, root.startDestination())
    val navigator = remember(backStack) { Navigator(backStack) }
    val entryProvider = remember(navigator, installers) {
        entryProvider {
            installers.forEach { installer -> with(installer) { install(navigator) } }
        }
    }

    // A notification tapped while the app was closed (or while the session was still being
    // restored) waits here until this graph can show it (R-NAV-13).
    val deepLinkRoutes = remember(koin) { koin.get<DeepLinkRoutes>() }
    val pendingDeepLink by deepLinkRoutes.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingDeepLink, root) {
        val stack = pendingDeepLink ?: return@LaunchedEffect
        if (root != RootState.Main) return@LaunchedEffect
        // A widget message tapped while that very chat is open (ADR 0049 §5) must not replace the
        // stack: the live chat view model then keeps the "jump to message" request instead of a
        // freshly created one racing it. A different target still gets the synthetic back stack.
        if (navigator.currentKey != stack.lastOrNull()) navigator.replaceAll(stack)
        deepLinkRoutes.consume(stack)
    }

    val inbox = remember(koin) { koin.get<IncomingShareInbox>() }
    val shares by inbox.pending.collectAsStateWithLifecycle()
    val inTransit by inbox.inTransit.collectAsStateWithLifecycle()
    val chatShare = remember(koin) { koin.get<ExternalChatShare>() }
    val delivered by chatShare.delivered.collectAsStateWithLifecycle()
    val completed by chatShare.completed.collectAsStateWithLifecycle()
    LaunchedEffect(delivered) { delivered?.let(inbox::finish) }
    LaunchedEffect(completed) {
        completed.forEach { id ->
            inbox.completeReceipt(id)
            chatShare.acknowledgeCompletion(id)
        }
    }
    // A graph that never creates its chat must not strand the share behind an invisible modal.
    LaunchedEffect(inTransit) {
        inTransit.forEach { id ->
            delay(30_000)
            if (id in inbox.inTransit.value) {
                chatShare.cancel(id)
                inbox.cancelTransfer(id)
            }
        }
    }

    val transitions = root.navTransitions()
    val sceneStrategies = remember { listOf(MetoBottomSheetSceneStrategy<NavKey>()) }

    CompositionLocalProvider(
        LocalViewModelStoreOwner provides graphOwner,
        // Lets container destinations (Home's tabs) render other features' entries without depending on them.
        LocalNavEntryProvider provides entryProvider,
    ) {
        GraphContainer(root = root) { contentAlignment ->
            // One layout above every destination, so a destination can hand an element to the next
            // one (a photo from its bubble into the viewer, P5). Destinations that are not given
            // the scope simply do not share anything.
            SharedTransitionLayout {
                CompositionLocalProvider(LocalMetoSharedTransition provides this) {
                    NavDisplay(
                        backStack = backStack,
                        onBack = { navigator.goBack() },
                        contentAlignment = contentAlignment,
                        entryDecorators = listOf(
                            rememberSaveableStateHolderNavEntryDecorator(),
                            rememberViewModelStoreNavEntryDecorator(),
                        ),
                        sceneStrategies = sceneStrategies,
                        sharedTransitionScope = this,
                        sizeTransform = transitions.sizeTransform,
                        // A step that hands an element over gets a crossfade, not the shared-axis
                        // slide: that element is already travelling between the two screens, and
                        // moving them too would put the same photo on two paths at once
                        // (R-MOT-13). Every other step keeps the graph's own transitions.
                        transitionSpec = {
                            if (navigator.isHeroStep) transitions.hero() else transitions.forward()
                        },
                        popTransitionSpec = {
                            if (navigator.isHeroStep) transitions.heroPop() else transitions.backward()
                        },
                        predictivePopTransitionSpec = {
                            if (navigator.isHeroStep) transitions.heroPop() else transitions.backward()
                        },
                        entryProvider = entryProvider,
                    )
                }
            }
            if (root == RootState.Main) shares.firstOrNull()?.takeUnless { it.id in inTransit }?.let { incoming ->
                ShareChooser(
                    share = incoming,
                    onDismiss = { inbox.dismiss(incoming.id) },
                    onChoose = { conversationId, text, asDocument ->
                        val documents = incoming.files.filter { asDocument || it.asDocument || it.file.isDocumentShare() }
                        val audio = incoming.files.filter { !asDocument && !it.asDocument && it.file.isAudioShare() }
                        val media = incoming.files.filterNot { it in documents || it in audio }
                        chatShare.prepare(incoming.id, conversationId, text, media.map { it.file }, audio.map { it.file }, documents.map { it.file })
                        inbox.start(incoming.id)
                        navigator.navigate(ChatRoute(conversationId))
                    },
                )
            }
        }
    }
}

/**
 * Presentation of a graph around its [NavDisplay].
 *
 * The auth graph is one persistent glass sheet over an animated backdrop, with the
 * [NavDisplay] *inside* the sheet: the blur surface and the backdrop are created once, and only
 * the sheet content animates (and the sheet resizes) while the user navigates. Destinations
 * reach the backdrop through [LocalMetoBackdropState].
 *
 * The other graphs capture their whole screen as [LocalMetoOverlayBackdropState], the backdrop
 * glass menus and popups blur.
 */
@Composable
private fun GraphContainer(
    root: RootState,
    content: @Composable (contentAlignment: Alignment) -> Unit,
) {
    // The dismissal iOS does not have, provided once for the whole app: a tap that no element
    // wanted puts the software keyboard away, so every screen answers it without wiring anything of
    // its own — the forms, the pickers, the sheets the nav host draws as scenes, and (through the
    // same local, which crosses their window) the bottom sheets (ADR 0061). A field, a button, a
    // bubble or a drag handle takes its own taps, so only the empty part of the screen answers.
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissal: () -> Unit = remember(focusManager, keyboard) {
        {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
    CompositionLocalProvider(
        LocalMetoKeyboardDismissal provides if (hasSystemKeyboardDismissal) null else dismissal,
    ) {
        when (root) {
            RootState.Auth -> {
                val backdropState = rememberMetoBackdropState()
                Box(modifier = Modifier.fillMaxSize().metoKeyboardDismissOnTapOutside()) {
                    MetoStarBackdrop(state = backdropState)
                    CompositionLocalProvider(LocalMetoBackdropState provides backdropState) {
                        MetoGlassSheet {
                            content(Alignment.TopCenter)
                        }
                    }
                }
            }

            RootState.Loading, RootState.Main -> {
                // Captures the whole graph so menus and popups (own windows) can blur what lies under them.
                val overlayBackdropState = rememberMetoBackdropState()
                Box(
                    modifier = Modifier.fillMaxSize().metoBackdropSource(overlayBackdropState),
                    propagateMinConstraints = true,
                ) {
                    CompositionLocalProvider(LocalMetoOverlayBackdropState provides overlayBackdropState) {
                        // The dismissal is a pointer handler and nothing else, so it lives *under*
                        // the capture rather than on the node that draws it: the graph's drawing
                        // chain stays free of everything that exists only to read taps.
                        Box(
                            modifier = Modifier.fillMaxSize().metoKeyboardDismissOnTapOutside(),
                            propagateMinConstraints = true,
                        ) {
                            content(Alignment.TopStart)
                        }
                    }
                }
            }
        }
    }
}

private fun RootState.navTransitions(): NavTransitions = when (this) {
    RootState.Auth -> NavTransitions.InSheet
    RootState.Loading, RootState.Main -> NavTransitions.SharedAxis
}

internal fun LocalFile.isAudioShare(): Boolean = when (mimeType?.substringBefore('/')) {
    "audio" -> true
    null -> name.substringAfterLast('.', "").lowercase() in MessageLimits.AUDIO_FILE_EXTENSIONS
    else -> false
}

internal fun LocalFile.isDocumentShare(): Boolean {
    if (isAudioShare()) return false
    return when (mimeType?.substringBefore('/')) {
        "image", "video" -> false
        null -> name.substringAfterLast('.', "").lowercase() !in setOf(
            "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "mp4", "mov", "m4v", "webm", "mkv", "3gp",
        )
        else -> true
    }
}
