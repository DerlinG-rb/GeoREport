package com.example.georeport.ui.common

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.georeport.R
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.card.MaterialCardView

internal const val DOCUMENTS_TAB = 4

/** Crea la vista del logotipo con los márgenes y la descripción compartidos. */
internal fun Context.brandRow() = ImageView(this).apply {
    setImageResource(R.drawable.geo_brand)
    scaleType = ImageView.ScaleType.FIT_START
    adjustViewBounds = true
    contentDescription = getString(R.string.app_name)
    layoutParams = LinearLayout.LayoutParams(dp(128), dp(43)).apply {
        marginStart = geoDimen(R.dimen.geo_space_16)
        topMargin = geoDimen(R.dimen.geo_space_8)
    }
}

/** Crea un texto con la tipografía y el tamaño de GeoREport. */
internal fun Context.designText(value: String, size: Float = 16f) = TextView(this).apply {
    text = value
    applyGeoText(size)
}

/** Construye una tarjeta con un contenedor vertical para el contenido recibido. */
internal fun Context.designPanel(tint: Int = R.color.mock_panel, build: LinearLayout.() -> Unit): MaterialCardView {
    val context = this
    return MaterialCardView(this).apply {
        setCardBackgroundColor(ContextCompat.getColor(context, tint))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.geoDimen(R.dimen.geo_space_12) }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val inset = context.geoDimen(R.dimen.geo_space_16)
            setPadding(inset, inset, inset, inset)
            build()
        })
    }
}

/** Construye las pestañas de navegación inferior según el rol y la sección activa. */
internal fun Context.reportNavigation(admin: Boolean, selected: Int, navigate: (Int) -> Unit) =
    BottomNavigationView(this).apply {
        background = android.graphics.drawable.LayerDrawable(arrayOf(
            android.graphics.drawable.ColorDrawable(ContextCompat.getColor(context, R.color.nav_divider)),
            android.graphics.drawable.ColorDrawable(ContextCompat.getColor(context, R.color.surface_card))
        )).apply { setLayerInset(1, 0, context.dp(1), 0, 0) }
        labelVisibilityMode = com.google.android.material.navigation.NavigationBarView.LABEL_VISIBILITY_LABELED
        val active = ContextCompat.getColor(context, R.color.primary_dark)
        val inactive = ContextCompat.getColor(context, R.color.text_secondary)
        val tint = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(active, inactive))
        itemIconTintList = tint
        itemTextColor = tint
        itemActiveIndicatorColor = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.primary_light))
        menu.add(0, 1, 0, if (admin) "Reportes" else "Inicio").setIcon(if (admin) R.drawable.ic_category else R.drawable.ic_home)
        menu.add(0, 2, 1, if (admin) "Envíos" else "Reportes").setIcon(if (admin) R.drawable.ic_send else R.drawable.ic_category)
        if (admin) menu.add(0, DOCUMENTS_TAB, 2, "Documentos").setIcon(R.drawable.ic_documents)
        menu.add(0, 3, 3, "Cuenta").setIcon(R.drawable.ic_person)
        selectedItemId = selected
        setOnItemSelectedListener {
            if (it.itemId != selectedItemId) navigate(it.itemId)
            false
        }
    }
