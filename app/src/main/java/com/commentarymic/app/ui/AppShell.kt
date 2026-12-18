package com.commentarymic.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.commentarymic.app.R
import com.commentarymic.app.data.settings.AppSettings
import kotlin.math.absoluteValue
import kotlinx.coroutines.launch

enum class Tab(val label: String, @param:DrawableRes val icon: Int) {
    LIVE("Live", R.drawable.ic_mic),
    RECORDINGS("Recordings", R.drawable.ic_library),
    SETTINGS("Settings", R.drawable.ic_settings),
}

private val BarHeight = 64.dp
private val BarMargin = 12.dp
private const val TabTransitionMillis = 320

// ponytail: three tabs and one overlay need no navigation library; add one when deep links arrive.
/**
 * Pages scroll under the floating bar, so each one is handed the [Dp] it must leave free at its bottom edge.
 * [swipeEnabled] is false while a hold is in progress, so a second finger cannot drag the Live page away.
 */
@Composable
fun AppShell(
    settings: AppSettings,
    onboarding: @Composable () -> Unit,
    live: @Composable (bottomInset: Dp) -> Unit,
    recordings: @Composable (bottomInset: Dp) -> Unit,
    settingsScreen: @Composable (bottomInset: Dp, openDiagnostics: () -> Unit) -> Unit,
    diagnostics: @Composable (back: () -> Unit) -> Unit,
    swipeEnabled: Boolean = true,
) {
    if (!settings.onboardingDone) {
        onboarding()
        return
    }
    // Remembered above the diagnostics return, so closing diagnostics lands back on the same page.
    val pager = rememberPagerState { Tab.entries.size }
    val showDiagnostics = rememberSaveable { mutableStateOf(false) }
    if (showDiagnostics.value) {
        BackHandler { showDiagnostics.value = false }
        diagnostics { showDiagnostics.value = false }
        return
    }
    val scope = rememberCoroutineScope()
    val backdrop = rememberGraphicsLayer()
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + BarHeight + BarMargin * 2
    Box(Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pager,
            userScrollEnabled = swipeEnabled,
            modifier = Modifier
                .fillMaxSize()
                // The pages are recorded into a layer so the bar can redraw, blurred, whatever lies beneath it.
                .drawWithContent {
                    backdrop.record { this@drawWithContent.drawContent() }
                    drawLayer(backdrop)
                }
                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .testTag("pager"),
        ) { page ->
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    // A page recedes as it leaves: it fades and shrinks slightly with its distance from centre.
                    val away = (pager.currentPage - page + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                    alpha = 1f - 0.5f * away
                    scaleX = 1f - 0.04f * away
                    scaleY = scaleX
                },
            ) {
                when (Tab.entries[page]) {
                    Tab.LIVE -> live(bottomInset)
                    Tab.RECORDINGS -> recordings(bottomInset)
                    Tab.SETTINGS -> settingsScreen(bottomInset) { showDiagnostics.value = true }
                }
            }
        }
        FloatingBar(
            pager = pager,
            backdrop = backdrop,
            // The system "remove animations" setting zeroes Compose's motion scale, which makes this a jump.
            onSelect = { tab ->
                scope.launch {
                    pager.animateScrollToPage(tab.ordinal, animationSpec = tween(TabTransitionMillis))
                }
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = BarMargin),
        )
    }
}

@Composable
private fun FloatingBar(pager: PagerState, backdrop: GraphicsLayer, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .height(BarHeight)
            .onPlaced { origin = it.positionInParent() }
            .shadow(12.dp, CircleShape)
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.4f), Color.White.copy(alpha = 0.06f))), CircleShape)
            .testTag("nav-bar"),
    ) {
        // Glass: the pages behind the bar, blurred (uniform blur needs API 31, which is minSdk), under a tint
        // strong enough that the labels stay readable whatever scrolls beneath.
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    val radius = 24.dp.toPx()
                    renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                    clip = true
                }
                .drawBehind {
                    drawRect(colors.surface)
                    translate(-origin.x, -origin.y) { drawLayer(backdrop) }
                },
        )
        Box(Modifier.matchParentSize().background(colors.surfaceContainerHigh.copy(alpha = 0.78f)))
        Row(
            Modifier
                .matchParentSize()
                .padding(4.dp)
                // The selected capsule tracks the pager continuously, so it follows the finger during a swipe.
                .drawBehind {
                    val slot = size.width / Tab.entries.size
                    val position = pager.currentPage + pager.currentPageOffsetFraction
                    val x = if (layoutDirection == LayoutDirection.Ltr) position * slot else size.width - (position + 1) * slot
                    drawRoundRect(colors.secondaryContainer, Offset(x, 0f), Size(slot, size.height), CornerRadius(size.height / 2))
                }
                .selectableGroup(),
        ) {
            Tab.entries.forEach { tab ->
                val selected = pager.currentPage == tab.ordinal
                val tint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(tab) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(painterResource(tab.icon), contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                    Text(tab.label, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
                }
            }
        }
    }
}
