package com.example.georeport.ui.common

import android.content.Context
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.georeport.R
import com.google.android.material.button.MaterialButton

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

internal fun Context.geoDimen(id: Int): Int = resources.getDimensionPixelSize(id)

fun TextView.applyGeoText(size: Float = 16f) {
    setTextAppearance(when {
        size >= 26f -> R.style.TextAppearance_GeoReport_Screen
        size >= 20f -> R.style.TextAppearance_GeoReport_Section
        size >= 17f -> R.style.TextAppearance_GeoReport_Card
        size <= 14f -> R.style.TextAppearance_GeoReport_Secondary
        else -> R.style.TextAppearance_GeoReport_Body
    })
    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
    setLineSpacing(context.dp(2).toFloat(), 1f)
    setPadding(0, context.dp(8), 0, context.dp(8))
}

fun MaterialButton.applyGeoButton() {
    isAllCaps = false
    setTextAppearance(R.style.TextAppearance_GeoReport_Button)
    minimumHeight = context.geoDimen(R.dimen.geo_control_height)
    cornerRadius = context.geoDimen(R.dimen.geo_control_radius)
    setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
}

fun MaterialButton.applyGeoSecondaryButton() {
    applyGeoButton()
    backgroundTintList = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(context, R.color.primary_light))
    setTextColor(ContextCompat.getColor(context, R.color.primary_dark))
    iconTint = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(context, R.color.primary_dark))
    elevation = 0f
}

internal fun Context.roundedSurface(color: Int, radiusDp: Int) =
    android.graphics.drawable.GradientDrawable().apply {
        setColor(ContextCompat.getColor(this@roundedSurface, color))
        cornerRadius = dp(radiusDp).toFloat()
    }

internal fun TextView.applyStatusPill(backgroundColor: Int, foregroundColor: Int) {
    setTextAppearance(R.style.TextAppearance_GeoReport_Small)
    setTextColor(ContextCompat.getColor(context, foregroundColor))
    setTypeface(typeface, android.graphics.Typeface.BOLD)
    background = context.roundedSurface(backgroundColor, 20)
    setPadding(context.dp(8), context.dp(3), context.dp(8), context.dp(3))
    layoutParams = android.widget.LinearLayout.LayoutParams(-2, -2)
}

internal fun MaterialButton.applyGeoDestructiveButton() {
    applyGeoButton()
    backgroundTintList = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(context, R.color.accent_red))
    setTextColor(ContextCompat.getColor(context, R.color.white))
}
