package com.example.georeport.ui.common

import android.graphics.Color
import android.view.View
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import androidx.core.view.doOnAttach
import com.example.georeport.R

data class UsableWindow(val widthDp: Int, val heightDp: Int, val keyboardVisible: Boolean)

/** Ajusta el contenido al espacio útil de la ventana cuando cambian las barras, el tamaño o el teclado. */
fun AppCompatActivity.fitScreenContent(root: View, onWindowChanged: (UsableWindow) -> Unit = {}) {
    // All three screens use a light background, also in the current night theme.
    enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.DKGRAY),
        navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.DKGRAY)
    )
    // The app intentionally keeps light surfaces in both system appearance modes.
    WindowCompat.getInsetsController(window, root).apply {
        isAppearanceLightStatusBars = true
        isAppearanceLightNavigationBars = true
    }
    val initialLeft = root.paddingLeft
    val initialTop = root.paddingTop
    val initialRight = root.paddingRight
    val initialBottom = root.paddingBottom
    val maxWidth = resources.getDimensionPixelSize(R.dimen.screen_content_max_width)

    var lastWindow: UsableWindow? = null
    ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
        val safe = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime()
        )
        val availableWidth = (view.width - safe.left - safe.right - initialLeft - initialRight)
            .coerceAtLeast(0)
        val extra = (availableWidth - maxWidth).coerceAtLeast(0)
        view.setPadding(
            initialLeft + safe.left + extra / 2,
            initialTop + safe.top,
            initialRight + safe.right + extra - extra / 2,
            initialBottom + safe.bottom
        )
        if (view.width > 0 && view.height > 0) {
            val density = view.resources.displayMetrics.density
            val usableHeight = (view.height - safe.top - safe.bottom - initialTop - initialBottom).coerceAtLeast(0)
            val window = UsableWindow(
                (minOf(availableWidth, maxWidth) / density).toInt(),
                (usableHeight / density).toInt(),
                insets.isVisible(WindowInsetsCompat.Type.ime())
            )
            if (lastWindow != window) {
                lastWindow = window
                onWindowChanged(window)
            }
        }
        // The root has already accounted for these spaces; do not apply them twice.
        WindowInsetsCompat.CONSUMED
    }
    root.addOnLayoutChangeListener { view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) ViewCompat.requestApplyInsets(view)
    }
    root.doOnAttach { ViewCompat.requestApplyInsets(it) }
}
