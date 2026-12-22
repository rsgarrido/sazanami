package io.github.rsgarrido.sazanami.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal data class SystemBarPresentation(
    val statusBarsVisible: Boolean,
    val navigationBarsVisible: Boolean,
    val behavior: Int,
    val lightStatusBars: Boolean,
    val lightNavigationBars: Boolean
)

/** Capture the owning Activity's presentation once per opening; never change that Activity. */
@Composable
internal fun rememberPlayerSystemBarPresentation(opening: Any): SystemBarPresentation? {
    val view = LocalView.current
    val activity = view.context.findActivity() ?: return null
    val window = activity.window
    fun capture(): SystemBarPresentation? {
        if (activity.window !== window || !view.isAttachedToWindow ||
            view.rootView !== window.decorView || view.windowToken == null ||
            view.windowToken != window.decorView.windowToken
        ) return null
        return readSystemBarPresentation(window)
    }
    val presentation = remember(opening, view, window) { mutableStateOf(capture()) }
    // Normally captured above, before Dialog creation. If the host is not ready yet,
    // wait for real insets instead of inventing visibility or remembering null forever.
    LaunchedEffect(presentation) {
        while (presentation.value == null) {
            withFrameNanos { }
            presentation.value = capture()
        }
    }
    return presentation.value
}

internal fun readSystemBarPresentation(window: Window): SystemBarPresentation? {
    val view = window.decorView
    if (!view.isAttachedToWindow || view.windowToken == null || view.rootView !== view) return null
    val rootInsets = view.rootWindowInsets ?: return null
    // API 29 needs this View's window visibility as well as the raw inset dimensions.
    val insets = WindowInsetsCompat.toWindowInsetsCompat(rootInsets, view)
    val controller = WindowCompat.getInsetsController(window, view)
    return SystemBarPresentation(
        statusBarsVisible = insets.isVisible(WindowInsetsCompat.Type.statusBars()),
        navigationBarsVisible = insets.isVisible(WindowInsetsCompat.Type.navigationBars()),
        behavior = controller.systemBarsBehavior,
        lightStatusBars = controller.isAppearanceLightStatusBars,
        lightNavigationBars = controller.isAppearanceLightNavigationBars
    )
}

internal fun applySystemBarPresentation(controller: WindowInsetsControllerCompat, presentation: SystemBarPresentation) {
    controller.systemBarsBehavior = presentation.behavior
    controller.isAppearanceLightStatusBars = presentation.lightStatusBars
    controller.isAppearanceLightNavigationBars = presentation.lightNavigationBars
    if (presentation.statusBarsVisible) controller.show(WindowInsetsCompat.Type.statusBars())
    else controller.hide(WindowInsetsCompat.Type.statusBars())
    if (presentation.navigationBarsVisible) controller.show(WindowInsetsCompat.Type.navigationBars())
    else controller.hide(WindowInsetsCompat.Type.navigationBars())
}

/** A Dialog has its own controller. Preserve the source presentation through focus acquisition. */
@Composable
internal fun PreserveDialogSystemBarsEffect(window: Window?, presentation: SystemBarPresentation?) {
    DisposableEffect(window, presentation) {
        if (window == null || presentation == null) {
            onDispose {}
        } else {
            val view = window.decorView
            val controller = WindowCompat.getInsetsController(window, view)
            val listener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
                if (focused) applySystemBarPresentation(controller, presentation)
            }
            val observer = view.viewTreeObserver
            observer.addOnWindowFocusChangeListener(listener)
            applySystemBarPresentation(controller, presentation)
            onDispose {
                if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener)
                else view.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
                // This window is being discarded. Do not show bars on the still-mounted player.
            }
        }
    }
}

internal enum class PlayerSystemBarVisibility { Ordinary, StatusBarHidden, Immersive }

/** One visibility owner for the Activity. Policy changes update it in place, including on focus return. */
@Composable
internal fun PlayerSystemBarVisibilityEffect(visibility: PlayerSystemBarVisibility) {
    val view = LocalView.current
    val activity = view.context.findActivity() ?: return
    val window = activity.window
    val owner = remember(view, window) {
        PlayerSystemBarVisibilityOwner(WindowCompat.getInsetsController(window, view))
    }
    DisposableEffect(owner) {
        val decor = window.decorView
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (focused && activity.window === window && decor.isAttachedToWindow) owner.reapply()
        }
        var focusObserver: ViewTreeObserver? = null
        fun removeFocusListener() {
            val observer = focusObserver ?: return
            if (observer.isAlive) observer.removeOnWindowFocusChangeListener(focusListener)
            else decor.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            focusObserver = null
        }
        fun registerFocusListener() {
            removeFocusListener()
            if (decor.isAttachedToWindow) {
                decor.viewTreeObserver.also {
                    it.addOnWindowFocusChangeListener(focusListener)
                    focusObserver = it
                }
            }
        }
        val attachmentListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                registerFocusListener()
                if (activity.window === window && v.hasWindowFocus()) owner.reapply()
            }
            override fun onViewDetachedFromWindow(v: View) = removeFocusListener()
        }
        // Dialogs keep their own existing policy and never replace this Activity observer.
        decor.addOnAttachStateChangeListener(attachmentListener)
        registerFocusListener()
        onDispose {
            decor.removeOnAttachStateChangeListener(attachmentListener)
            removeFocusListener()
            if (activity.window === window) owner.apply(PlayerSystemBarVisibility.Ordinary)
        }
    }
    SideEffect {
        if (activity.window === window) owner.apply(visibility)
    }
}

private class PlayerSystemBarVisibilityOwner(private val controller: WindowInsetsControllerCompat) {
    private var applied: PlayerSystemBarVisibility? = null

    fun apply(visibility: PlayerSystemBarVisibility) {
        if (applied != visibility) update(visibility)
    }

    fun reapply() {
        applied?.let(::update)
    }

    private fun update(visibility: PlayerSystemBarVisibility) {
        val status = WindowInsetsCompat.Type.statusBars()
        val system = WindowInsetsCompat.Type.systemBars()
        when (visibility) {
            PlayerSystemBarVisibility.Ordinary ->
                controller.show(if (applied == PlayerSystemBarVisibility.StatusBarHidden) status else system)
            PlayerSystemBarVisibility.StatusBarHidden -> {
                // Drop only the former retro owner's requests. Preserve navigation during a
                // Default preset change and keep the platform's current edge-gesture behavior.
                if (applied == PlayerSystemBarVisibility.Immersive) {
                    controller.show(system and status.inv())
                }
                controller.hide(status)
            }
            PlayerSystemBarVisibility.Immersive -> {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(system)
            }
        }
        applied = visibility
    }
}

internal tailrec fun Context.findActivity(): Activity? {
    return when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
