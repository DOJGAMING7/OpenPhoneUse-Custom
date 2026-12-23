package com.phoneuse.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.phoneuse.R
import com.phoneuse.agent.ControlOwner
import com.phoneuse.agent.HumanControlLockManager
import com.phoneuse.agent.LiveTelemetryTracker
import com.phoneuse.agent.MasterAiMode
import com.phoneuse.app.AppGraph
import com.phoneuse.overlay.OverlayLifecycleOwner
import com.phoneuse.screen.ScreenMetricsHelper
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.theme.PhoneUseTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class PiPActionMode(val label: String) {
    CHAT("Chat"),
    ACT("Act"),
    AUTO("AUTO"),
}

/**
 * Freedive-style draggable, collapsible Material 3 Floating PiP Window.
 *
 * WindowManager Focus Safety:
 * - Keeps FLAG_NOT_FOCUSABLE | FLAG_LAYOUT_IN_SCREEN active by default so touches outside
 *   pass straight through to the underlying app.
 * - Temporarily removes FLAG_NOT_FOCUSABLE ONLY when the user taps inside the PiP text input box.
 * - Immediately restores FLAG_NOT_FOCUSABLE + hides soft keyboard on Send (➤) or Collapse.
 * - Clamps (x, y) inside live screen bounds whenever display orientation rotates.
 */
object FloatingPiPWindowManager {
    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var displayManager: DisplayManager? = null
    private var view: ComposeView? = null
    private var params: WindowManager.LayoutParams? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var appContext: Context? = null
    private var activeJob: Job? = null
    private var snapAnimator: ValueAnimator? = null

    private val _showing = MutableStateFlow(false)
    val showing: StateFlow<Boolean> = _showing.asStateFlow()

    private val _collapsed = MutableStateFlow(false)
    val collapsed: StateFlow<Boolean> = _collapsed.asStateFlow()

    private val _actionMode = MutableStateFlow(PiPActionMode.AUTO)
    val actionMode: StateFlow<PiPActionMode> = _actionMode.asStateFlow()

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            clampIntoBounds()
        }
    }

    fun show(context: Context): Boolean {
        val app = context.applicationContext
        if (!Settings.canDrawOverlays(app)) return false
        appContext = app
        main.post {
            if (view != null) {
                clampIntoBounds()
                return@post
            }
            val windowManager = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val dm = app.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val owner = OverlayLifecycleOwner()
            owner.resume()
            val metrics = ScreenMetricsHelper.current(app)
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                },
                DEFAULT_FLAGS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 24
                y = (metrics.heightPx * 0.14f).toInt()
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }

            val composeView = ComposeView(app).apply {
                setViewTreeLifecycleOwner(owner)
                setViewTreeViewModelStoreOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    val dark = isSystemInDarkTheme()
                    PhoneUseTheme(dark = dark, dynamicColor = true) {
                        FloatingPiPContent(
                            onDragBy = { dx, dy -> moveBy(dx, dy) },
                            onSnapToEdge = { snapToNearestEdge() },
                            onRequestKeyboardFocus = { setFocusable(true) },
                            onReleaseKeyboardFocus = {
                                setFocusable(false)
                                hideKeyboard(this)
                            },
                            onToggleCollapse = {
                                val next = !_collapsed.value
                                _collapsed.value = next
                                if (next) {
                                    setFocusable(false)
                                    hideKeyboard(this)
                                    main.postDelayed({ snapToNearestEdge() }, 180L)
                                } else {
                                    main.postDelayed({ clampIntoBounds() }, 80L)
                                }
                            },
                            onAbort = {
                                activeJob?.cancel()
                                activeJob = null
                                LiveTelemetryTracker.finishRun("ABORTED")
                                LiveTelemetryTracker.addChat("SYSTEM", "Stopped by user")
                            },
                            onClose = { dismiss() },
                            onStartJob = { job -> activeJob = job },
                        )
                    }
                }
            }

            runCatching {
                windowManager.addView(composeView, lp)
                dm.registerDisplayListener(displayListener, main)
                wm = windowManager
                displayManager = dm
                view = composeView
                params = lp
                lifecycleOwner = owner
                _showing.value = true
                VisualLineOverlayView.attachIfPermitted(app)
            }.onFailure {
                owner.destroy()
            }
        }
        return true
    }

    fun dismiss() {
        main.post {
            snapAnimator?.cancel()
            snapAnimator = null
            activeJob?.cancel()
            activeJob = null
            displayManager?.let { runCatching { it.unregisterDisplayListener(displayListener) } }
            val v = view
            val w = wm
            if (v != null && w != null) {
                hideKeyboard(v)
                runCatching { w.removeView(v) }
            }
            lifecycleOwner?.destroy()
            lifecycleOwner = null
            view = null
            wm = null
            displayManager = null
            params = null
            _showing.value = false
        }
    }

    private fun setFocusable(focusable: Boolean) {
        main.post {
            val lp = params ?: return@post
            val v = view ?: return@post
            val w = wm ?: return@post
            val nextFlags = if (focusable) {
                DEFAULT_FLAGS and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            } else {
                DEFAULT_FLAGS
            }
            if (lp.flags != nextFlags) {
                lp.flags = nextFlags
                runCatching { w.updateViewLayout(v, lp) }
            }
        }
    }

    private fun hideKeyboard(v: android.view.View) {
        val imm = v.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(v.windowToken, 0)
    }

    private fun moveBy(dx: Float, dy: Float) {
        snapAnimator?.cancel()
        val lp = params ?: return
        val v = view ?: return
        val w = wm ?: return
        val ctx = appContext ?: return
        val metrics = ScreenMetricsHelper.current(ctx)
        val clamped = metrics.clampOverlayOrigin(
            x = (lp.x + dx).toInt(),
            y = (lp.y + dy).toInt(),
            overlayWidth = v.width.coerceAtLeast(120),
            overlayHeight = v.height.coerceAtLeast(80),
        )
        lp.x = clamped.first
        lp.y = clamped.second
        runCatching { w.updateViewLayout(v, lp) }
    }

    /** Smoothly docks the minimized PiP logo bubble to the nearest left or right screen edge. */
    private fun snapToNearestEdge() {
        main.post {
            val lp = params ?: return@post
            val v = view ?: return@post
            val w = wm ?: return@post
            val ctx = appContext ?: return@post
            val metrics = ScreenMetricsHelper.current(ctx)
            val widthPx = v.width.coerceAtLeast((56 * metrics.density).toInt())
            val heightPx = v.height.coerceAtLeast((56 * metrics.density).toInt())
            val margin = (10 * metrics.density).toInt()
            val clamped = metrics.clampOverlayOrigin(lp.x, lp.y, widthPx, heightPx, marginPx = margin)
            val startX = clamped.first
            val centerX = startX + widthPx / 2
            val targetX = if (centerX < metrics.widthPx / 2) {
                margin
            } else {
                maxOf(margin, metrics.widthPx - widthPx - margin)
            }
            lp.y = clamped.second
            if (startX == targetX) {
                lp.x = targetX
                runCatching { w.updateViewLayout(v, lp) }
                return@post
            }
            snapAnimator?.cancel()
            snapAnimator = ValueAnimator.ofInt(startX, targetX).apply {
                duration = 280L
                interpolator = OvershootInterpolator(0.9f)
                addUpdateListener { anim ->
                    val curView = view ?: return@addUpdateListener
                    val curWm = wm ?: return@addUpdateListener
                    val curLp = params ?: return@addUpdateListener
                    curLp.x = anim.animatedValue as Int
                    runCatching { curWm.updateViewLayout(curView, curLp) }
                }
                start()
            }
        }
    }

    private fun clampIntoBounds() {
        main.post {
            val lp = params ?: return@post
            val v = view ?: return@post
            val w = wm ?: return@post
            val ctx = appContext ?: return@post
            val metrics = ScreenMetricsHelper.current(ctx)
            val clamped = metrics.clampOverlayOrigin(
                x = lp.x,
                y = lp.y,
                overlayWidth = v.width.coerceAtLeast(120),
                overlayHeight = v.height.coerceAtLeast(80),
            )
            if (lp.x != clamped.first || lp.y != clamped.second) {
                lp.x = clamped.first
                lp.y = clamped.second
                runCatching { w.updateViewLayout(v, lp) }
            }
            if (_collapsed.value) snapToNearestEdge()
        }
    }

    fun setActionMode(mode: PiPActionMode) {
        _actionMode.value = mode
    }

    private const val DEFAULT_FLAGS =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
}

/** Renders the app's native adaptive launcher icon into an ImageBitmap safely for Compose. */
private fun loadAppLauncherBitmap(context: Context): ImageBitmap? {
    val drawable: Drawable = runCatching {
        context.packageManager.getApplicationIcon(context.packageName)
    }.getOrNull() ?: runCatching {
        context.getDrawable(R.mipmap.ic_launcher)
    }.getOrNull() ?: return null

    val sizePx = (96 * context.resources.displayMetrics.density).toInt().coerceIn(72, 256)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bitmap.asImageBitmap()
}

@Composable
private fun FloatingPiPContent(
    onDragBy: (Float, Float) -> Unit,
    onSnapToEdge: () -> Unit,
    onRequestKeyboardFocus: () -> Unit,
    onReleaseKeyboardFocus: () -> Unit,
    onToggleCollapse: () -> Unit,
    onAbort: () -> Unit,
    onClose: () -> Unit,
    onStartJob: (Job) -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val appIcon = remember(context) { loadAppLauncherBitmap(context) }
    val telemetry by LiveTelemetryTracker.state.collectAsState()
    val owner by HumanControlLockManager.owner.collectAsState()
    val awaitingGuidance by AppGraph.stuckEscalation.awaitingUserGuidance.collectAsState()
    val collapsed by FloatingPiPWindowManager.collapsed.collectAsState()
    val actionMode by FloatingPiPWindowManager.actionMode.collectAsState()
    val masterMode by AppGraph.orchestrator.masterAiMode.collectAsState()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    // Live status ring color: error (Strike 7), tertiary (Human Takeover), primary (AI Active)
    val statusRingColor by animateColorAsState(
        targetValue = when {
            awaitingGuidance -> cs.error
            owner == ControlOwner.HUMAN -> cs.tertiary
            else -> cs.primary
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "pipStatusRing",
    )

    val pulseTransition = rememberInfiniteTransition(label = "pipPulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (telemetry.running || awaitingGuidance) 1.07f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pipPulseScale",
    )

    val bubbleInteraction = remember { MutableInteractionSource() }
    val bubblePressed by bubbleInteraction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (bubblePressed) 0.91f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "pipPressScale",
    )

    // Live 0.1s stopwatch tick while running
    LaunchedEffect(telemetry.running) {
        while (telemetry.running) {
            LiveTelemetryTracker.tickStopwatch()
            delay(100L)
        }
    }

    LaunchedEffect(telemetry.chatLog.size) {
        if (telemetry.chatLog.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(telemetry.chatLog.lastIndex) }
        }
    }

    Box(
        modifier = Modifier
            .padding(4.dp)
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            ),
    ) {
        // Minimized circular app-launcher-logo bubble (48dp × 48dp)
        AnimatedVisibility(
            visible = collapsed,
            enter = fadeIn(animationSpec = tween(180)) + scaleIn(
                initialScale = 0.72f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
            ),
            exit = fadeOut(animationSpec = tween(140)) + scaleOut(targetScale = 0.72f),
        ) {
            Surface(
                shape = CircleShape,
                color = cs.surfaceContainer.copy(alpha = 0.96f),
                border = BorderStroke(2.5.dp, statusRingColor),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .size(48.dp)
                    .graphicsLayer {
                        val s = pulseScale * pressScale
                        scaleX = s
                        scaleY = s
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragEnd = { onSnapToEdge() },
                            onDragCancel = { onSnapToEdge() },
                        ) { change, dragAmount ->
                            change.consume()
                            onDragBy(dragAmount.x, dragAmount.y)
                        }
                    }
                    .clickable(
                        interactionSource = bubbleInteraction,
                        indication = null,
                        onClick = onToggleCollapse,
                    ),
            ) {
                Box(modifier = Modifier.fillMaxSize().padding(4.dp), contentAlignment = Alignment.Center) {
                    if (appIcon != null) {
                        Image(
                            bitmap = appIcon,
                            contentDescription = "OpenPhoneUse PiP",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(CircleShape),
                        )
                    } else {
                        Text(
                            text = if (owner == ControlOwner.AI) "AI" else "YOU",
                            color = cs.primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        // Expanded Material 3 PiP chat/control card
        AnimatedVisibility(
            visible = !collapsed,
            enter = fadeIn(animationSpec = tween(200)) + scaleIn(
                initialScale = 0.88f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
            ),
            exit = fadeOut(animationSpec = tween(140)) + scaleOut(targetScale = 0.88f),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = cs.surfaceContainer.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, cs.outlineVariant),
                shadowElevation = 8.dp,
                modifier = Modifier.width(308.dp),
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    // Header bar (draggable) with compact 20dp app logo
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    onDragBy(dragAmount.x, dragAmount.y)
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .border(1.5.dp, statusRingColor, CircleShape)
                                    .padding(1.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (appIcon != null) {
                                    Image(
                                        bitmap = appIcon,
                                        contentDescription = "App logo",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                                    )
                                }
                            }
                            // [🔒 AI / 🔓 YOU] 1-Tap Human Takeover pill
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (owner == ControlOwner.AI) cs.primary else cs.secondaryContainer)
                                    .clickable { HumanControlLockManager.toggle() }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = if (owner == ControlOwner.AI) "🔒 AI" else "🔓 YOU",
                                    color = if (owner == ControlOwner.AI) cs.onPrimary else cs.onSecondaryContainer,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Text(
                                text = telemetry.stopwatchText,
                                color = cs.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (telemetry.running) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(cs.errorContainer)
                                        .clickable(onClick = onAbort)
                                        .padding(horizontal = 7.dp, vertical = 3.dp),
                                ) {
                                    Text("⏹", color = cs.onErrorContainer, fontSize = 11.sp)
                                }
                            }
                            Text(
                                text = "▴",
                                color = cs.onSurface,
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(onClick = onToggleCollapse)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                            Text(
                                text = "✕",
                                color = cs.onSurfaceVariant,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(onClick = onClose)
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))

            // Mode & Master AI pills + Token telemetry
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    PiPActionMode.entries.forEach { m ->
                        val active = m == actionMode
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (active) cs.primary else cs.surfaceContainerHigh)
                                .clickable { FloatingPiPWindowManager.setActionMode(m) }
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = when (m) {
                                    PiPActionMode.CHAT -> "💬"
                                    PiPActionMode.ACT -> "🤖"
                                    PiPActionMode.AUTO -> "AUTO"
                                },
                                color = if (active) cs.onPrimary else cs.onSurfaceVariant,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                val masterLabel = when (masterMode) {
                    MasterAiMode.OFF -> "M:OFF"
                    MasterAiMode.AUTO -> "M:AUTO"
                    MasterAiMode.ALWAYS_ON -> "M:ON"
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(cs.secondaryContainer)
                        .clickable {
                            val next = when (masterMode) {
                                MasterAiMode.OFF -> MasterAiMode.AUTO
                                MasterAiMode.AUTO -> MasterAiMode.ALWAYS_ON
                                MasterAiMode.ALWAYS_ON -> MasterAiMode.OFF
                            }
                            AppGraph.customConfig.setMasterMode(next)
                            AppGraph.orchestrator.setMasterAiMode(next)
                        }
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(masterLabel, color = cs.onSecondaryContainer, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = "${telemetry.activeTierLabel} · in ${telemetry.lastInputTokens} / out ${telemetry.lastOutputTokens} · sum ${telemetry.sessionInputTokens + telemetry.sessionOutputTokens}",
                color = cs.onSurfaceVariant,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // Live SSE streaming thoughts/content preview (toggleable Thinking viewer)
            var showPiPThought by remember { mutableStateOf(false) }
            if (telemetry.liveThought.isNotBlank() || telemetry.liveContent.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(cs.surfaceContainerHigh)
                        .clickable(enabled = telemetry.liveThought.isNotBlank()) { showPiPThought = !showPiPThought }
                        .padding(6.dp),
                ) {
                    Column {
                        if (telemetry.liveThought.isNotBlank()) {
                            Text(
                                text = if (showPiPThought) "💭 Thinking ▴" else "💭 Show thinking ▾",
                                color = cs.primary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (showPiPThought) {
                                Text(
                                    text = telemetry.liveThought.takeLast(400),
                                    color = cs.onSurfaceVariant,
                                    fontSize = 10.sp,
                                    lineHeight = 13.sp,
                                )
                            }
                        }
                        if (telemetry.liveContent.isNotBlank()) {
                            Text(
                                text = telemetry.liveContent.takeLast(160),
                                color = cs.onSurface,
                                fontSize = 11.sp,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Scrollable mini-chat log
            Spacer(Modifier.height(6.dp))
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp, max = 148.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(cs.surfaceContainerLowest)
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (telemetry.chatLog.isEmpty()) {
                    item {
                        Text(
                            text = if (awaitingGuidance) "Strike 7: reply below to guide the next step." else "Ready. Type a command or question.",
                            color = cs.onSurfaceVariant,
                            fontSize = 11.sp,
                        )
                    }
                }
                items(telemetry.chatLog, key = { it.id }) { entry ->
                    Text(
                        text = "${entry.role}: ${entry.text}",
                        color = if (entry.role == "USER") cs.primary else cs.onSurface,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            // Input bar with strict focus-safety toggling
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surfaceContainerHigh)
                        .clickable { onRequestKeyboardFocus() }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    if (inputText.isEmpty()) {
                        Text(
                            text = if (awaitingGuidance) "Reply to resume..." else "Ask or instruct...",
                            color = cs.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                    BasicTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        textStyle = TextStyle(color = cs.onSurface, fontSize = 12.sp),
                        cursorBrush = SolidColor(cs.primary),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { fs ->
                                if (fs.isFocused) onRequestKeyboardFocus()
                            },
                    )
                }
                FilledTonalButton(
                    onClick = {
                        val prompt = inputText.trim()
                        inputText = ""
                        focusManager.clearFocus()
                        onReleaseKeyboardFocus()
                        if (prompt.isEmpty()) return@FilledTonalButton

                        if (AppGraph.stuckEscalation.submitUserGuidance(prompt)) {
                            LiveTelemetryTracker.addChat("USER", "(Resume) $prompt")
                            return@FilledTonalButton
                        }

                        val readOnly = when (actionMode) {
                            PiPActionMode.CHAT -> true
                            PiPActionMode.ACT -> false
                            PiPActionMode.AUTO -> prompt.endsWith("?") || prompt.lowercase().startsWith("what ") || prompt.lowercase().startsWith("why ")
                        }
                        val job = scope.launch {
                            val cfg = AppGraph.customConfig.data.value.toOrchestratorConfig()
                            runCatching {
                                AppGraph.orchestrator.runGoal(
                                    goal = prompt,
                                    device = PhoneUseAccessibilityService.instance?.controller,
                                    config = cfg,
                                    readOnlyChat = readOnly,
                                )
                            }.onFailure { err ->
                                LiveTelemetryTracker.finishRun("ERROR")
                                LiveTelemetryTracker.addChat("SYSTEM", err.message ?: "Error running task")
                            }
                        }
                        onStartJob(job)
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = cs.primary,
                        contentColor = cs.onPrimary,
                    ),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("➤", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        }
        }
    }
}
