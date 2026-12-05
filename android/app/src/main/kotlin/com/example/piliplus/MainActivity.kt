package com.example.piliplus

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Insets
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager.LayoutParams
import androidx.annotation.RequiresApi
import com.ryanheise.audioservice.AudioServiceActivity
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.android.FlutterView
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The vehicle launcher owns the Activity window. This channel reports its
 * bounds, pushes window transitions in real time, and manages insets inside
 * the Activity without requesting a new host layout.
 */
class MainActivity : AudioServiceActivity() {
    companion object {
        private const val CAR_WINDOW_CHANNEL = "com.example.piliplus/car_window"
        private const val FULL_SIZE_THRESHOLD = 0.90
        private const val SPLIT_SIZE_THRESHOLD = 0.86
        private const val MAX_FULL_SIZE_RATIO = 1.10

        // AudioService can retain the Flutter engine across Activity recreation.
        private var carViewportEnabled = false
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var carWindowChannel: MethodChannel? = null
    private var carViewportView: FlutterView? = null
    private var lastPushedWindowSignature: String? = null
    private var pushPending = false

    private val pushWindowStateRunnable = Runnable {
        pushPending = false
        val channel = carWindowChannel ?: return@Runnable
        val state = readWindowState()
        val signature = listOf(
            state["hostWindowState"],
            state["isInMultiWindowMode"],
            state["currentWidthPx"],
            state["currentHeightPx"],
            state["currentBoundsLeftPx"],
            state["currentBoundsTopPx"],
            state["insetTop"],
            state["insetBottom"],
        ).joinToString("|")
        if (signature == lastPushedWindowSignature) return@Runnable
        lastPushedWindowSignature = signature
        channel.invokeMethod("onWindowStateChanged", state)
    }

    private val refreshInsetsOnLayout = View.OnLayoutChangeListener {
        view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
            view.requestApplyInsets()
            scheduleWindowStatePush()
        }
    }

    private data class PhysicalDisplay(
        val displayId: Int,
        val width: Int,
        val height: Int,
    )

    private data class DisplayCandidate(
        val physical: PhysicalDisplay,
        val width: Int,
        val height: Int,
        val areaGap: Long,
        val dimensionGap: Int,
        val aspectGap: Double,
    )

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val channel = MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            CAR_WINDOW_CHANNEL,
        )
        channel.setMethodCallHandler { call, result ->
            when (call.method) {
                "getWindowState" -> result.success(readWindowState())
                "configureViewport" -> {
                    carViewportEnabled = true
                    configureCarViewport()
                    result.success(null)
                }
                else -> result.notImplemented()
            }
        }
        carWindowChannel = channel
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        mainHandler.removeCallbacks(pushWindowStateRunnable)
        carWindowChannel?.setMethodCallHandler(null)
        carWindowChannel = null
        super.cleanUpFlutterEngine(flutterEngine)
    }

    private fun scheduleWindowStatePush() {
        if (!carViewportEnabled || carWindowChannel == null) return
        if (pushPending) return
        pushPending = true
        mainHandler.post(pushWindowStateRunnable)
    }

    private fun configureCarViewport() {
        // Flutter reads the typed IME inset from API 30. Older embedders need
        // adjustResize to deliver the legacy keyboard inset.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val flutterView = findViewById<FlutterView>(FlutterActivity.FLUTTER_VIEW_ID) ?: return
        if (carViewportView === flutterView) return
        carViewportView = flutterView

        // The keyboard can cover this view without resizing or panning its
        // native surface. Flutter lays out only the visible content above it.
        val softInputState = window.attributes.softInputMode and
            LayoutParams.SOFT_INPUT_MASK_ADJUST.inv()
        window.setSoftInputMode(softInputState or LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        flutterView.setOnApplyWindowInsetsListener { view, insets ->
            val normalized = runCatching { fitBottomBarInsetsToView(view, insets) }
                .getOrDefault(insets)
            scheduleWindowStatePush()
            view.onApplyWindowInsets(normalized)
        }
        flutterView.addOnLayoutChangeListener(refreshInsetsOnLayout)
        flutterView.requestApplyInsets()
        scheduleWindowStatePush()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun fitBottomBarInsetsToView(view: View, insets: WindowInsets): WindowInsets {
        val navigation = WindowInsets.Type.navigationBars()
        val barTypes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            intArrayOf(navigation, WindowInsets.Type.systemOverlays())
        } else {
            intArrayOf(navigation)
        }
        if (view.width == 0 || view.height == 0 ||
            barTypes.none { insets.getInsets(it).bottom > 0 }
        ) return insets

        // A host may already end its app pane above the display's dock while
        // forwarding the display-wide bar height to Flutter. Cap only the
        // bottom insets, using bounds in the same display space.
        val current = windowManager.currentWindowMetrics.bounds
        val maximum = windowManager.maximumWindowMetrics
        val bounds = maximum.bounds
        if (!bounds.contains(current)) return insets
        val origin = IntArray(2).also(view::getLocationOnScreen)
        val viewBottom = origin[1] + view.height
        if (!current.contains(origin[0], origin[1], origin[0] + view.width, viewBottom)) {
            return insets
        }
        var adjusted: WindowInsets.Builder? = null
        for (type in barTypes) {
            val reported = insets.getInsets(type)
            val barHeight = maximum.windowInsets.getInsetsIgnoringVisibility(type).bottom
            if (reported.bottom == 0 || barHeight <= 0 || barHeight >= bounds.height()) continue
            val overlap = (viewBottom - (bounds.bottom - barHeight)).coerceAtLeast(0)
            if (overlap >= reported.bottom) continue
            val builder = adjusted ?: WindowInsets.Builder(insets).also { adjusted = it }
            builder.setInsets(type, Insets.of(reported.left, reported.top, reported.right, overlap))
        }
        return adjusted?.build() ?: insets
    }

    /**
     * Only a built-in display mode is a trusted physical-panel reference.
     * Android car launchers can wrap the right-hand pane in TYPE_VIRTUAL (or
     * overlay/Wi-Fi displays), whose mode is merely the pane size. Those modes
     * must never authorize immersive system UI.
     */
    private fun isBuiltInDisplay(display: Display): Boolean {
        val builtInType = runCatching {
            Display::class.java.getField("TYPE_BUILT_IN").getInt(null)
        }.getOrNull()
        val displayType = runCatching {
            Display::class.java.getMethod("getType").invoke(display) as? Int
        }.getOrNull()
        return if (builtInType != null && displayType != null) {
            displayType == builtInType
        } else {
            display.displayId == Display.DEFAULT_DISPLAY
        }
    }

    @Suppress("DEPRECATION")
    private fun physicalDisplay(display: Display): PhysicalDisplay? {
        if (!isBuiltInDisplay(display) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 &&
                !display.isValid)
        ) {
            return null
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        val mode = runCatching { display.mode }.getOrNull() ?: return null
        if (mode.physicalWidth <= 0 || mode.physicalHeight <= 0) return null
        return PhysicalDisplay(
            displayId = display.displayId,
            width = mode.physicalWidth,
            height = mode.physicalHeight,
        )
    }

    private fun orientedCandidates(
        physical: PhysicalDisplay,
        currentWidth: Int,
        currentHeight: Int,
    ): List<DisplayCandidate> {
        if (currentWidth <= 0 || currentHeight <= 0) return emptyList()
        val edgeTolerance = max(12, max(physical.width, physical.height) / 100)
        val currentArea = currentWidth.toLong() * currentHeight.toLong()
        val orientations = if (physical.width != physical.height) {
            listOf(
                physical.width to physical.height,
                physical.height to physical.width,
            )
        } else {
            listOf(physical.width to physical.height)
        }
        return orientations.mapNotNull { (panelWidth, panelHeight) ->
            val widthRatio = currentWidth.toDouble() / panelWidth
            val heightRatio = currentHeight.toDouble() / panelHeight
            if (currentWidth > panelWidth + edgeTolerance ||
                currentHeight > panelHeight + edgeTolerance ||
                widthRatio < 0.40 ||
                heightRatio < 0.40
            ) {
                return@mapNotNull null
            }
            val panelArea = panelWidth.toLong() * panelHeight.toLong()
            val areaGap = (panelArea - currentArea).coerceAtLeast(0)
            val dimensionGap =
                (panelWidth - currentWidth).coerceAtLeast(0) +
                    (panelHeight - currentHeight).coerceAtLeast(0)
            val currentAspect = currentWidth.toDouble() / currentHeight
            val panelAspect = panelWidth.toDouble() / panelHeight
            DisplayCandidate(
                physical = physical,
                width = panelWidth,
                height = panelHeight,
                areaGap = areaGap,
                dimensionGap = dimensionGap,
                aspectGap = abs(currentAspect - panelAspect),
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun readPhysicalDisplay(
        targetDisplay: Display?,
        currentWidth: Int,
        currentHeight: Int,
    ): PhysicalDisplay? {
        val displayManager = getSystemService(Context.DISPLAY_SERVICE)
            as? DisplayManager ?: return null
        val visibleDisplays = try {
            displayManager.getDisplays().toList()
        } catch (_: RuntimeException) {
            return null
        }
        val trustedDisplays = visibleDisplays.mapNotNull(::physicalDisplay)

        val targetPhysical = targetDisplay?.let(::physicalDisplay)
        if (targetPhysical != null) {
            return trustedDisplays.firstOrNull {
                it.displayId == targetPhysical.displayId
            } ?: targetPhysical
        }

        if (trustedDisplays.isEmpty()) return null
        val candidates = trustedDisplays.flatMap {
            orientedCandidates(it, currentWidth, currentHeight)
        }
        val best = candidates.minWithOrNull(
            compareBy<DisplayCandidate>(
                { it.areaGap },
                { it.dimensionGap },
                { it.aspectGap },
            ),
        ) ?: return null
        val tiedDisplayIds = candidates.filter {
            it.areaGap == best.areaGap &&
                it.dimensionGap == best.dimensionGap &&
                abs(it.aspectGap - best.aspectGap) <= 0.01
        }.map { it.physical.displayId }.toSet()
        if (tiedDisplayIds.size > 1) return null
        return best.physical.copy(width = best.width, height = best.height)
    }

    @Suppress("DEPRECATION")
    private fun readWindowState(): Map<String, Any> {
        val density = resources.displayMetrics.density.toDouble().coerceAtLeast(1.0)
        val targetDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            windowManager.defaultDisplay
        }
        val isMultiWindow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            isInMultiWindowMode
        val isAutomotive = packageManager.hasSystemFeature(
            PackageManager.FEATURE_AUTOMOTIVE,
        )

        val currentWidth: Int
        val currentHeight: Int
        var currentBoundsLeft = 0
        var currentBoundsTop = 0
        var currentBoundsRight = 0
        var currentBoundsBottom = 0
        var insetLeft = 0
        var insetTop = 0
        var insetRight = 0
        var insetBottom = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val currentMetrics = windowManager.currentWindowMetrics
            val bounds = currentMetrics.bounds
            currentWidth = bounds.width()
            currentHeight = bounds.height()
            currentBoundsLeft = bounds.left
            currentBoundsTop = bounds.top
            currentBoundsRight = bounds.right
            currentBoundsBottom = bounds.bottom
            val insetTypes = WindowInsets.Type.statusBars() or
                WindowInsets.Type.navigationBars() or
                WindowInsets.Type.displayCutout() or
                WindowInsets.Type.tappableElement() or
                WindowInsets.Type.mandatorySystemGestures()
            val insets = currentMetrics.windowInsets.getInsetsIgnoringVisibility(insetTypes)
            insetLeft = insets.left
            insetTop = insets.top
            insetRight = insets.right
            insetBottom = insets.bottom
        } else {
            currentWidth = window.decorView.width.takeIf { it > 0 }
                ?: resources.displayMetrics.widthPixels
            currentHeight = window.decorView.height.takeIf { it > 0 }
                ?: resources.displayMetrics.heightPixels
            currentBoundsRight = currentWidth
            currentBoundsBottom = currentHeight
        }
        val physical = readPhysicalDisplay(targetDisplay, currentWidth, currentHeight)
        val physicalWidth = physical?.width ?: 0
        val physicalHeight = physical?.height ?: 0

        val directWidthRatio = if (physicalWidth > 0) {
            currentWidth.toDouble() / physicalWidth
        } else {
            0.0
        }
        val directHeightRatio = if (physicalHeight > 0) {
            currentHeight.toDouble() / physicalHeight
        } else {
            0.0
        }
        val swappedWidthRatio = if (physicalHeight > 0) {
            currentWidth.toDouble() / physicalHeight
        } else {
            0.0
        }
        val swappedHeightRatio = if (physicalWidth > 0) {
            currentHeight.toDouble() / physicalWidth
        } else {
            0.0
        }
        val useSwappedPanel = min(swappedWidthRatio, swappedHeightRatio) >
            min(directWidthRatio, directHeightRatio)
        val panelWidth = if (useSwappedPanel) physicalHeight else physicalWidth
        val panelHeight = if (useSwappedPanel) physicalWidth else physicalHeight
        val widthRatio = if (panelWidth > 0) {
            currentWidth.toDouble() / panelWidth
        } else {
            0.0
        }
        val heightRatio = if (panelHeight > 0) {
            currentHeight.toDouble() / panelHeight
        } else {
            0.0
        }
        val edgeTolerance = max(12, max(panelWidth, panelHeight) / 100)
        val startsAtDisplayOrigin =
            abs(currentBoundsLeft) <= edgeTolerance &&
                abs(currentBoundsTop) <= edgeTolerance
        val fillsReliablePanel = physical != null &&
            widthRatio >= FULL_SIZE_THRESHOLD &&
            heightRatio >= FULL_SIZE_THRESHOLD &&
            widthRatio <= MAX_FULL_SIZE_RATIO &&
            heightRatio <= MAX_FULL_SIZE_RATIO &&
            startsAtDisplayOrigin
        val hasReliableConstrainedBounds = physical != null &&
            (widthRatio < SPLIT_SIZE_THRESHOLD ||
                heightRatio < SPLIT_SIZE_THRESHOLD ||
                !startsAtDisplayOrigin)
        val hostWindowState = when {
            isMultiWindow -> "split"
            fillsReliablePanel -> "full"
            hasReliableConstrainedBounds -> "split"
            else -> "unknown"
        }

        return mapOf(
            "schemaVersion" to 1,
            "isAutomotive" to isAutomotive,
            "isInMultiWindowMode" to isMultiWindow,
            "hostWindowState" to hostWindowState,
            "width" to currentWidth / density,
            "height" to currentHeight / density,
            "maximumWidth" to if (panelWidth > 0) panelWidth / density else 0,
            "maximumHeight" to if (panelHeight > 0) panelHeight / density else 0,
            "widthRatio" to widthRatio,
            "heightRatio" to heightRatio,
            "currentWidthPx" to currentWidth,
            "currentHeightPx" to currentHeight,
            "currentBoundsLeftPx" to currentBoundsLeft,
            "currentBoundsTopPx" to currentBoundsTop,
            "currentBoundsRightPx" to currentBoundsRight,
            "currentBoundsBottomPx" to currentBoundsBottom,
            "physicalWidthPx" to physicalWidth,
            "physicalHeightPx" to physicalHeight,
            "physicalDisplayReliable" to (physical != null),
            "insetLeft" to insetLeft / density,
            "insetTop" to insetTop / density,
            "insetRight" to insetRight / density,
            "insetBottom" to insetBottom / density,
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (AndroidHelper.isFoldable) {
            AndroidHelper.ToDart.onConfigurationChanged?.run()
        }
        scheduleWindowStatePush()
    }

    override fun onMultiWindowModeChanged(
        isInMultiWindowMode: Boolean,
        newConfig: Configuration?,
    ) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        scheduleWindowStatePush()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (carViewportEnabled) configureCarViewport()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(pushWindowStateRunnable)
        carViewportView?.removeOnLayoutChangeListener(refreshInsetsOnLayout)
        carViewportView?.setOnApplyWindowInsetsListener(null)
        carViewportView = null
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        AndroidHelper.ToDart.onUserLeaveHint?.run()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration?,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        AndroidHelper.isPipMode = isInPictureInPictureMode
    }
}
