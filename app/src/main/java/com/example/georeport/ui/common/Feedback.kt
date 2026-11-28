package com.example.georeport.ui.common

import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.content.res.AppCompatResources
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.georeport.R
import com.example.georeport.data.ServerException
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import java.io.IOException

internal enum class FeedbackTone(val surface: Int, val foreground: Int, val icon: Int) {
    SUCCESS(R.color.success_light, R.color.success_green, R.drawable.ic_check_circle),
    ERROR(R.color.status_red, R.color.accent_red, R.drawable.ic_feedback_error),
    WARNING(R.color.mock_warning, R.color.status_on_warning, R.drawable.ic_feedback_warning),
    INFO(R.color.primary_light, R.color.primary_dark, R.drawable.ic_feedback_info);

    /** Carga el icono del tipo de aviso y aplica su color. */
    fun iconDrawable(context: Context): Drawable =
        DrawableCompat.wrap(checkNotNull(AppCompatResources.getDrawable(context, icon)).mutate()).apply {
            DrawableCompat.setTint(this, context.getColor(foreground))
        }
}

private data class ActiveFeedback(val message: String, val tone: FeedbackTone, val snackbar: Snackbar)

/** Muestra un aviso temporal ajustado a la ventana y evita repetir un mensaje activo. */
internal fun View.showFeedback(message: CharSequence, tone: FeedbackTone, navigation: View? = null) {
    val windowContent = rootView.findViewById<FrameLayout>(android.R.id.content) ?: return
    val screen = windowContent.getChildAt(0) ?: return
    val previous = windowContent.getTag(R.id.geo_active_feedback) as? ActiveFeedback
    if (previous != null && previous.message == message.toString() &&
        previous.tone == tone && previous.snackbar.isShownOrQueued
    ) return

    val host = windowContent.findViewById<CoordinatorLayout>(R.id.geo_feedback_host)
        ?: windowContent.addFeedbackHost(screen, navigation)
    val snackbar = Snackbar.make(host, message, Snackbar.LENGTH_LONG)
        .setTextMaxLines(Int.MAX_VALUE)
        .setMaxInlineActionWidth(context.dp(64))
        .setAction(R.string.feedback_close) { }
        .setActionTextColor(context.getColor(tone.foreground))
    snackbar.view.apply {
        background = context.roundedSurface(tone.surface, 16)
        elevation = context.dp(4).toFloat()
        findViewById<TextView>(com.google.android.material.R.id.snackbar_text).apply {
            setTextAppearance(R.style.TextAppearance_GeoReport_Secondary)
            setTextColor(context.getColor(R.color.text_primary))
            setCompoundDrawablesRelativeWithIntrinsicBounds(tone.iconDrawable(context), null, null, null)
            compoundDrawablePadding = context.dp(8)
        }
        findViewById<Button>(com.google.android.material.R.id.snackbar_action).apply {
            isAllCaps = false
            minHeight = context.dp(48)
            minWidth = context.dp(48)
        }
    }
    snackbar.setBackgroundTint(context.getColor(tone.surface))
    snackbar.addCallback(object : Snackbar.Callback() {
        /** Limpia la referencia al aviso cuando termina de mostrarse. */
        override fun onDismissed(transientBottomBar: Snackbar, event: Int) {
            val active = windowContent.getTag(R.id.geo_active_feedback) as? ActiveFeedback
            if (active?.snackbar === snackbar) windowContent.setTag(R.id.geo_active_feedback, null)
        }
    })
    windowContent.setTag(R.id.geo_active_feedback, ActiveFeedback(message.toString(), tone, snackbar))
    snackbar.show()
}

/** Añade un contenedor para avisos que respeta los márgenes del sistema y la barra de navegación. */
private fun FrameLayout.addFeedbackHost(screen: View, navigation: View?): CoordinatorLayout {
    val host = CoordinatorLayout(context).apply { id = R.id.geo_feedback_host }
    ViewCompat.setOnApplyWindowInsetsListener(host) { _, _ -> WindowInsetsCompat.CONSUMED }
    val spacing = context.dp(8)
    val position = ViewTreeObserver.OnGlobalLayoutListener {
        val navHeight = navigation?.takeIf { it.isShown }?.height ?: 0
        val left = screen.paddingLeft + spacing
        val right = screen.paddingRight + spacing
        val bottom = screen.paddingBottom + navHeight + spacing
        if (host.paddingLeft != left || host.paddingRight != right ||
            host.paddingTop != screen.paddingTop || host.paddingBottom != bottom
        ) {
            host.setPadding(left, screen.paddingTop, right, bottom)
        }
    }
    position.onGlobalLayout()
    addView(host, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    viewTreeObserver.addOnGlobalLayoutListener(position)
    host.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        /** Recibe el evento de conexión a la ventana. La limpieza se realiza al desconectar. */
        override fun onViewAttachedToWindow(view: View) = Unit
        /** Retira los observadores del contenedor al salir de la ventana. */
        override fun onViewDetachedFromWindow(view: View) {
            if (viewTreeObserver.isAlive) viewTreeObserver.removeOnGlobalLayoutListener(position)
            host.removeOnAttachStateChangeListener(this)
        }
    })
    return host
}

/** Muestra un aviso temporal a partir de un texto de los recursos de Android. */
internal fun View.showFeedback(@StringRes message: Int, tone: FeedbackTone, navigation: View? = null) =
    showFeedback(context.getText(message), tone, navigation)

/** Actualiza o esconde un aviso en línea y anuncia sus cambios a los servicios de accesibilidad. */
internal fun TextView.setInlineFeedback(message: CharSequence, tone: FeedbackTone = FeedbackTone.INFO) {
    if (text == message && tag == tone) {
        visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
        return
    }
    tag = tone
    text = message
    visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    applyGeoText(14f)
    gravity = Gravity.START or Gravity.CENTER_VERTICAL
    background = context.roundedSurface(tone.surface, 12)
    setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
    setCompoundDrawablesRelativeWithIntrinsicBounds(tone.iconDrawable(context), null, null, null)
    compoundDrawablePadding = context.dp(8)
}

/** Crea un diálogo Material con el tema compartido y su icono cuando corresponde. */
internal fun Context.geoAlertDialog(tone: FeedbackTone? = null): MaterialAlertDialogBuilder =
    MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_GeoReport_FeedbackDialog)
        .setBackground(roundedSurface(R.color.surface_card, 24))
        .apply { tone?.let { setIcon(it.iconDrawable(context)) } }

/** Presenta un aviso con título, mensaje y detalle o acción secundaria opcionales. */
internal fun Context.showFeedbackDialog(
    tone: FeedbackTone,
    title: CharSequence,
    message: CharSequence,
    detail: CharSequence? = null,
    secondary: CharSequence? = null,
    onSecondary: (() -> Unit)? = null,
    cancelable: Boolean = true
) {
    val body = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(20), dp(20), dp(20), dp(8))
        addView(ImageView(context).apply {
            background = context.roundedSurface(tone.surface, 24)
            setImageDrawable(tone.iconDrawable(context))
            scaleType = ImageView.ScaleType.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(TextView(context).apply {
            applyGeoText(20f)
            gravity = Gravity.CENTER
            text = title
            ViewCompat.setAccessibilityHeading(this, true)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(TextView(context).apply {
            applyGeoText(16f)
            gravity = Gravity.CENTER
            text = message
            setPadding(0, 0, 0, 0)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        detail?.let { detailText ->
            addView(TextView(context).apply {
                applyGeoText(14f)
                gravity = Gravity.CENTER
                text = detailText
                setTextColor(context.getColor(R.color.text_secondary))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }
    val scroll = ScrollView(this).apply {
        addView(body)
        ViewCompat.setAccessibilityPaneTitle(this, title)
    }
    val dialog = geoAlertDialog()
        .setView(scroll)
        .setCancelable(cancelable)
        .setPositiveButton(R.string.dialog_btn_ok, null)
        .apply { secondary?.let { setNegativeButton(it) { _, _ -> onSecondary?.invoke() } } }
        .show()
    dialog.getButton(DialogInterface.BUTTON_POSITIVE).apply {
        elevation = 0f
        backgroundTintList = null
        background = RippleDrawable(
            ColorStateList.valueOf(context.getColor(R.color.primary_blue)),
            context.roundedSurface(R.color.primary_dark, 12),
            null
        )
        setTextColor(context.getColor(R.color.white))
    }
}

/** Selecciona un mensaje para errores de red, límites de solicitudes u otros fallos. */
internal fun Exception.connectionFeedback(fallback: String): String = when {
    this is ServerException && status == 429 -> "Espera un momento antes de volver a intentarlo."
    this is IOException -> "Revisa tu conexión e inténtalo de nuevo."
    else -> fallback
}

/** Devuelve una indicación de nuevo inicio de sesión cuando la credencial expiró o falta. */
internal fun Exception.sessionFeedback(): String? = when {
    this is ServerException && status == 401 -> "Vuelve a iniciar sesión para continuar."
    message == "La sesión del servidor expiró. Cierra sesión e inicia nuevamente" -> "Vuelve a iniciar sesión para continuar."
    message == "Inicia sesión nuevamente para acceder al servidor" -> "Vuelve a iniciar sesión para continuar."
    else -> null
}

/** Traduce los errores de nombre y celular devueltos por el servidor. */
internal fun ServerException.profileValidationFeedback(): String? = when (message) {
    "Escribe un nombre de hasta 150 caracteres" -> "Escribe un nombre de hasta 150 caracteres."
    "Ingresa un celular válido (mínimo 7 dígitos)" -> "Ingresa un teléfono de hasta 30 caracteres con al menos 7 dígitos."
    else -> null
}
