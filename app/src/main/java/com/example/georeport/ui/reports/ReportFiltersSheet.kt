package com.example.georeport.ui.reports

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import com.example.georeport.R
import com.example.georeport.domain.ReportState
import com.example.georeport.ui.common.applyGeoButton
import com.example.georeport.ui.common.applyGeoText
import com.example.georeport.ui.common.dp
import com.example.georeport.ui.common.geoAlertDialog
import com.example.georeport.ui.common.roundedSurface
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton

internal data class ReportFilterSelection(
    val state: ReportState? = null,
    val category: String? = null,
    val ageDays: Int = 0,
    val newest: Boolean = true
) {
    val activeCount: Int get() = listOf(state != null, category != null, ageDays != 0).count { it }
}

/** Devuelve la etiqueta de estado que usa la lista de filtros. */
internal fun ReportState.reportFilterLabel() =
    if (this == ReportState.CANALIZADO) "Derivado a la institución" else displayLabel()

/** Expresa el período de búsqueda o indica que se aceptan todas las fechas. */
internal fun reportDateFilterLabel(days: Int) = if (days == 0) "Cualquier fecha" else "Últimos $days días"

internal class ReportFiltersSheet(
    context: Context,
    initial: ReportFilterSelection,
    categories: List<String>,
    stateDefaultLabel: String = "Todos los estados",
    stateLabel: (ReportState) -> String = { it.reportFilterLabel() },
    availableStates: List<ReportState> = ReportState.entries,
    onApply: (ReportFilterSelection) -> Unit
) : BottomSheetDialog(context, R.style.ThemeOverlay_GeoReport_ReportFilters) {
    private var draft = initial
    private val navy = this.context.getColor(R.color.text_primary)
    private val green = this.context.getColor(R.color.primary_dark)
    private val white = this.context.getColor(R.color.white)

    init {
        val form = LinearLayout(this.context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(20), context.dp(12), context.dp(20), context.dp(16))
        }
        ViewCompat.setAccessibilityPaneTitle(form, "Filtrar reportes")
        addHeader(form)

        val states = listOf(FilterOption<ReportState?>(null, stateDefaultLabel)) +
            availableStates.map { state -> FilterOption(state, stateLabel(state), stateDescription(state)) }
        val categoryOptions = listOf(FilterOption<String?>(null, "Todas las categorías")) +
            categories.map { category -> FilterOption(category, category) }
        val dates = listOf(0, 7, 30).map { days -> FilterOption(days, reportDateFilterLabel(days)) }
        val orders = listOf(FilterOption(true, "Más recientes"), FilterOption(false, "Más antiguos"))

        val stateField = addField(form, "Estado", "Seleccionar estado", states, { draft.state }) {
            draft = draft.copy(state = it)
        }
        val categoryField = addField(form, "Categoría", "Seleccionar categoría", categoryOptions, { draft.category }) {
            draft = draft.copy(category = it)
        }
        val dateField = addField(form, "Fecha de creación", "Seleccionar fecha de creación", dates, { draft.ageDays }) {
            draft = draft.copy(ageDays = it)
        }
        val orderField = addField(form, "Ordenar por", "Seleccionar orden", orders, { draft.newest }, topMargin = 24) {
            draft = draft.copy(newest = it)
        }

        form.addView(sheetButton("Aplicar filtros").apply {
            backgroundTintList = ColorStateList.valueOf(green)
            setTextColor(white)
            setOnClickListener {
                dismiss()
                onApply(draft)
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(24) })
        form.addView(sheetButton("Limpiar filtros").apply {
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            rippleColor = ColorStateList.valueOf(context.getColor(R.color.primary_light))
            setTextColor(green)
            setOnClickListener {
                draft = ReportFilterSelection()
                stateField.text = states.first().label
                categoryField.text = categoryOptions.first().label
                dateField.text = dates.first().label
                orderField.text = orders.first().label
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(4) })

        setContentView(NestedScrollView(this.context).apply { addView(form) })
        setCanceledOnTouchOutside(true)
        behavior.skipCollapsed = true
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
        window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
    }

    /** Añade el encabezado del panel con su título y botón para cerrarlo. */
    private fun addHeader(form: LinearLayout) {
        form.addView(View(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = context.roundedSurface(R.color.input_border, 2)
        }, LinearLayout.LayoutParams(context.dp(32), context.dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = context.dp(8)
        })
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(context).apply {
            text = "Filtrar reportes"
            applyGeoText(20f)
            ViewCompat.setAccessibilityHeading(this, true)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(ImageButton(context).apply {
            val ripple = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
            setBackgroundResource(ripple.resourceId)
            setImageResource(R.drawable.ic_report_filter_close)
            imageTintList = ColorStateList.valueOf(navy)
            contentDescription = "Cerrar filtros"
            scaleType = ImageView.ScaleType.CENTER
            setOnClickListener { dismiss() }
        }, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        form.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private data class FilterOption<out T>(val value: T, val label: String, val description: String? = null)

    /** Añade una etiqueta y un selector cuyo texto cambia con la opción elegida. */
    private fun <T> addField(
        form: LinearLayout,
        label: String,
        pickerTitle: String,
        options: List<FilterOption<T>>,
        current: () -> T,
        topMargin: Int = 12,
        onSelect: (T) -> Unit
    ): MaterialButton {
        val field = sheetButton(options.first { it.value == current() }.label).apply {
            id = View.generateViewId()
            setTextAppearance(R.style.TextAppearance_GeoReport_Body)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setTextColor(navy)
            backgroundTintList = ColorStateList.valueOf(context.getColor(R.color.report_filter_field))
            rippleColor = ColorStateList.valueOf(context.getColor(R.color.primary_light))
            strokeColor = ColorStateList.valueOf(context.getColor(R.color.report_filter_border))
            strokeWidth = context.dp(1)
            setIconResource(R.drawable.ic_report_filter_expand)
            iconTint = ColorStateList.valueOf(navy)
            iconGravity = MaterialButton.ICON_GRAVITY_END
            iconPadding = context.dp(8)
            setOnClickListener {
                showOptions(pickerTitle, options, current()) { option ->
                    onSelect(option.value)
                    text = option.label
                }
            }
        }
        form.addView(TextView(context).apply {
            text = label
            applyGeoText(14f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, context.dp(4))
            labelFor = field.id
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { this.topMargin = context.dp(topMargin) })
        form.addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return field
    }

    /** Crea un botón con el estilo y las dimensiones del panel de filtros. */
    private fun sheetButton(title: String) = MaterialButton(context).apply {
        text = title
        insetTop = 0
        insetBottom = 0
        applyGeoButton()
        stateListAnimator = null
        elevation = 0f
        setSingleLine(false)
    }

    /** Abre las opciones disponibles y sitúa la lista cerca de la selección vigente. */
    private fun <T> showOptions(
        title: String,
        options: List<FilterOption<T>>,
        current: T,
        onSelect: (FilterOption<T>) -> Unit
    ) {
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(12), context.dp(4), context.dp(12), context.dp(4))
        }
        val scroll = ScrollView(context).apply { addView(rows) }
        val picker = context.geoAlertDialog()
            .setTitle(title)
            .setView(scroll)
            .setNegativeButton("Cancelar", null)
            .create()
        options.forEach { option ->
            val selected = option.value == current
            val row = optionRow(option, selected).apply {
                setOnClickListener {
                    picker.dismiss()
                    onSelect(option)
                }
            }
            rows.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = context.dp(4)
            })
            if (selected) scroll.post { scroll.scrollTo(0, row.top) }
        }
        picker.show()
    }

    /** Construye una opción accesible con su descripción y el indicador de selección. */
    private fun optionRow(option: FilterOption<*>, selected: Boolean) = LinearLayout(context).apply {
        minimumHeight = context.dp(48)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
        isFocusable = true
        isSelected = selected
        contentDescription = option.description?.let { "${option.label}. $it" } ?: option.label
        background = RippleDrawable(
            ColorStateList.valueOf(context.getColor(R.color.stroke_light)),
            if (selected) context.roundedSurface(R.color.primary_light, 12) else null,
            context.roundedSurface(R.color.white, 12)
        )
        val copy = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(TextView(context).apply {
                text = option.label
                applyGeoText(16f)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, 0)
            })
            option.description?.let { description ->
                addView(TextView(context).apply {
                    text = description
                    applyGeoText(14f)
                    setTextColor(context.getColor(R.color.text_secondary))
                    setPadding(0, context.dp(2), 0, 0)
                })
            }
        }
        addView(copy, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(ImageView(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setImageResource(R.drawable.ic_check_circle)
            imageTintList = ColorStateList.valueOf(green)
            visibility = if (selected) View.VISIBLE else View.INVISIBLE
        }, LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { marginStart = context.dp(8) })
    }

    /** Explica los estados de aprobación y derivación dentro del selector. */
    private fun stateDescription(state: ReportState) = when (state) {
        ReportState.APROBADO -> "Pendiente de derivación."
        ReportState.CANALIZADO -> "Recepción confirmada por la institución."
        else -> null
    }
}
