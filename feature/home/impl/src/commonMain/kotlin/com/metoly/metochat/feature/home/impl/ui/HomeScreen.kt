package com.metoly.metochat.feature.home.impl.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.metoly.metochat.core.designsystem.component.MetoGlassNavigationBar
import com.metoly.metochat.core.designsystem.component.MetoGlassNavigationBarItem
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.layout.LocalMetoBottomBarInset
import com.metoly.metochat.core.navigation.LocalNavEntryProvider
import com.metoly.metochat.feature.home.impl.navigation.HomeTab
import com.metoly.metochat.feature.home.impl.navigation.HomeTabSceneStrategy
import com.metoly.metochat.feature.home.impl.navigation.HomeTabTransitions.slideBetweenTabs
import com.metoly.metochat.feature.home.impl.navigation.HomeTabsState
import com.metoly.metochat.feature.home.impl.navigation.homeTabEntryProvider
import com.metoly.metochat.feature.home.impl.navigation.rememberHomeTabsState
import org.jetbrains.compose.resources.stringResource

/**
 * Home: a nested Navigation 3 display with one entry per opened tab, under a floating glass
 * navigation bar. Tab entries (state and ViewModels) live as long as Home is on the root back
 * stack. The bar is drawn above the tabs, blurs them, and its measured height is provided as
 * [LocalMetoBottomBarInset] so every tab can keep its content clear of it.
 */
@Composable
internal fun HomeScreen(modifier: Modifier = Modifier) {
    val rootEntryProvider = LocalNavEntryProvider.current
    val tabsState = rememberHomeTabsState()
    val backdropState = rememberMetoBackdropState()
    val density = LocalDensity.current
    var bottomBarHeight by remember { mutableStateOf(0.dp) }

    val tabEntryProvider = remember(rootEntryProvider, tabsState) {
        homeTabEntryProvider(rootEntryProvider, tabsState::reselections)
    }
    val sceneStrategies = remember { listOf(HomeTabSceneStrategy()) }

    Box(modifier = modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalMetoBottomBarInset provides bottomBarHeight) {
            NavDisplay(
                backStack = tabsState.backStack,
                onBack = tabsState::onBack,
                modifier = Modifier.fillMaxSize().metoBackdropSource(backdropState),
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator<HomeTab>(),
                    rememberViewModelStoreNavEntryDecorator<HomeTab>(),
                ),
                sceneStrategies = sceneStrategies,
                transitionSpec = { slideBetweenTabs() },
                popTransitionSpec = { slideBetweenTabs() },
                predictivePopTransitionSpec = { slideBetweenTabs() },
                entryProvider = tabEntryProvider,
            )
        }
        // TEMP test: a high-contrast strip behind the bottom bar, to see whether the lens bends the
        // backdrop outside the bar. Remove after the check.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(TEST_STRIP_HEIGHT)
                .metoBackdropSource(backdropState)
                .drawBehind { drawChecker() },
        )
        CompositionLocalProvider(LocalMetoBackdropState provides backdropState) {
            HomeBottomBar(
                tabsState = tabsState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(1f)
                    .onSizeChanged { size -> bottomBarHeight = with(density) { size.height.toDp() } },
            )
        }
    }
}

@Composable
private fun HomeBottomBar(tabsState: HomeTabsState, modifier: Modifier = Modifier) {
    val tabs = HomeTab.entries
    val selectedTab = tabsState.selectedTab
    MetoGlassNavigationBar(
        selectedIndex = selectedTab.ordinal,
        itemCount = tabs.size,
        onSelect = { index -> tabsState.select(tabs[index]) },
        modifier = modifier,
    ) {
        tabs.forEach { tab ->
            MetoGlassNavigationBarItem(
                selected = tab == selectedTab,
                onSelect = { tabsState.select(tab) },
                icon = tab.icon,
                label = stringResource(tab.label),
            )
        }
    }
}

/** TEMP: height of the test strip. */
private val TEST_STRIP_HEIGHT = 110.dp

/** TEMP: side of one checker square, so the lens bending shows against a pattern. */
private val TEST_CHECKER_CELL = 16.dp

/** TEMP: a red and white checker, so refraction at the lens rim is visible. */
private fun DrawScope.drawChecker() {
    val cell = TEST_CHECKER_CELL.toPx()
    var row = 0
    var y = 0f
    while (y < size.height) {
        var col = 0
        var x = 0f
        while (x < size.width) {
            val color = if ((row + col) % 2 == 0) Color(0xFFE53935) else Color.White
            drawRect(color = color, topLeft = Offset(x, y), size = Size(cell, cell))
            x += cell
            col++
        }
        y += cell
        row++
    }
}
