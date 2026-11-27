package com.example.georeport.ui.reports

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.doOnLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textfield.TextInputEditText
import androidx.core.content.ContextCompat
import com.example.georeport.R
import android.text.InputType
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.georeport.data.*
import com.example.georeport.domain.*
import com.example.georeport.ui.common.*
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.*
import java.util.Date
import java.text.DateFormat

class ReportsActivity : AppCompatActivity() {
    private val service by lazy { ReportService(this) }
    private var deliveries = false
    private var quickFilter = 0
    private var maxAgeDays = 0
    private var deliveryAttempts = emptyMap<String, List<String>>()
    private lateinit var navigationHost: LinearLayout
    private var usableWindow: UsableWindow? = null
    private lateinit var toolbarHost: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var toolbarHost: LinearLayout
    private lateinit var reportScroll: ScrollView
    private lateinit var status: TextView
    private lateinit var body: LinearLayout
    private var selectedId: String? = null
    private var stateFilter = "Todos"
    private var categoryFilter = "Todas"
    private var newest = true
    private var query = ""
    private var cachedRows = emptyList<Tracking>()
    private lateinit var results: LinearLayout
    private lateinit var resultCount: TextView
    private lateinit var reportSearch: TextInputEditText
    private lateinit var reportFilterButton: MaterialButton
    private lateinit var appliedFilterChips: ChipGroup
    private lateinit var reportTabs: ChipGroup
    private var emptyMyReportsConfirmed = true
    private var visibleCount = 20
    private lateinit var reportScroll: ScrollView
    private data class ListPhoto(val report: IncidentReport, val image: ImageView, val edge: Int, var job: Job? = null)
    private val listPhotos = mutableListOf<ListPhoto>()
    private val visibleRect = android.graphics.Rect()
    private var renderedCount = 0
    private var moreButton: View? = null
    private var lastCardRow: LinearLayout? = null
    private var searchJob: Job? = null
    private val photoJobs = mutableListOf<Job>()
    private var job: Job? = null
    private var busy = false
    private val admin get() = intent.getBooleanExtra("admin", false)
    private val requiredRole get() = if(admin) Role.ADMINISTRADOR else Role.CIUDADANO

    /** Construye la pantalla y restaura el estado de presentación. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        deliveries = admin && (savedInstanceState?.getBoolean("deliveries") ?: intent.getBooleanExtra("deliveries", false))
        quickFilter = savedInstanceState?.getInt("quickFilter") ?: 0
        maxAgeDays = savedInstanceState?.getInt("maxAgeDays") ?: 0
        selectedId = savedInstanceState?.getString("report") ?: intent.getStringExtra("report")
        stateFilter = savedInstanceState?.getString("state") ?: "Todos"
        categoryFilter = savedInstanceState?.getString("category") ?: "Todas"
        query = savedInstanceState?.getString("query") ?: ""
        newest = savedInstanceState?.getBoolean("newest", true) ?: true
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(geoDimen(R.dimen.geo_space_16), geoDimen(R.dimen.geo_space_16), geoDimen(R.dimen.geo_space_16), geoDimen(R.dimen.geo_space_16)); setBackgroundColor(ContextCompat.getColor(this@ReportsActivity, R.color.bg_light)) }
        reportScroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@ReportsActivity, R.color.bg_light))
            addView(content)
            setOnScrollChangeListener { _, _, _, _, _ -> refreshVisiblePhotos() }
        }
        toolbarHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        navigationHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(toolbarHost, LinearLayout.LayoutParams(-1, -2))
            addView(reportScroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(navigationHost, LinearLayout.LayoutParams(-1, -2))
        }
        setContentView(root)
        fitScreenContent(root) { window ->
            usableWindow = window
            updateWindowChrome()
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (busy) return
                if (selectedId == null) finish() else { selectedId = null; refresh() }
            }
        })
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("deliveries", deliveries)
        outState.putInt("quickFilter", quickFilter)
        outState.putInt("maxAgeDays", maxAgeDays)
        outState.putString("report", selectedId); outState.putString("state", stateFilter)
        outState.putString("category", categoryFilter); outState.putBoolean("newest", newest); outState.putString("query", query)
    }
    override fun onResume() { super.onResume(); if(SessionNavigation.require(this, requiredRole)) refresh() }
    private fun text(parent: LinearLayout, value: String, size: Float = 16f) = TextView(this).apply {
        text = value; applyGeoText(size); parent.addView(this)
    }
    private fun button(parent: LinearLayout, title: String, action: () -> Unit) = MaterialButton(this).apply {
        text = title; applyGeoButton(); parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }); setOnClickListener { if(!busy) action() }
    }
    /** Construye navegación y acciones de seguimiento. */
    private fun scaffold() {
        clearListPhotos()
        content.removeAllViews()
        reportScroll.scrollTo(0, 0)
        toolbarHost.removeAllViews()
        val toolbar = MaterialToolbar(this).apply {
            title = when {
                selectedId != null && deliveries -> "Derivación y seguimiento"
                selectedId != null && admin -> "Revisar reporte"
                selectedId != null -> "Seguimiento"
                deliveries -> "Envíos"
                admin -> "Reportes"
                else -> "Mis reportes"
            }
            setNavigationIcon(R.drawable.ic_arrow_back)
            navigationContentDescription = "Volver"
            setNavigationOnClickListener {
                if (busy) return@setNavigationOnClickListener
                if (selectedId == null) finish() else { selectedId = null; refresh() }
            }
            menu.add("Actualizar / Reintentar").setIcon(R.drawable.ic_refresh)
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM)
            menu.add("Incidencias cercanas")
            if (!admin) menu.add("Conectar servidor")
            menu.add("Sincronizar reportes")
            menu.add("Cerrar sesión")
            setOnMenuItemClickListener { item ->
                if (!busy) when (item.title.toString()) {
                    "Actualizar / Reintentar" -> refresh()
                    "Incidencias cercanas" -> startActivity(android.content.Intent(this@ReportsActivity, com.example.georeport.ui.ar.NearbyActivity::class.java))
                    "Conectar servidor" -> if (!admin) serverCredentials()
                    "Sincronizar reportes" -> refresh()
                    "Cerrar sesión" -> geoAlertDialog(FeedbackTone.WARNING)
                        .setTitle("¿Cerrar sesión?").setMessage("Tus reportes guardados se conservarán.")
                        .setNegativeButton("Cancelar", null)
                        .setPositiveButton("Cerrar sesión") { _, _ -> SessionNavigation.logout(this@ReportsActivity) }.show()
                }
                true
            }
        }
        toolbarHost.removeAllViews()
        toolbarHost.addView(brandRow())
        toolbarHost.addView(toolbar, LinearLayout.LayoutParams(-1, -2))
        navigationHost.removeAllViews()
        navigationHost.addView(reportNavigation(admin, if (!admin || deliveries) 2 else 1) { tab ->
            if (!busy) when {
                tab == 3 -> startActivity(android.content.Intent(this, com.example.georeport.ui.profile.ProfileActivity::class.java))
                !admin -> SessionNavigation.route(this)
                else -> {
                    deliveries = tab == 2
                    selectedId = null
                    quickFilter = 0
                    refresh()
                }
            }
        })
        updateWindowChrome()
        status = text(content, "").apply { setInlineFeedback("Cargando…") }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; content.addView(this) }
    }
    private fun updateWindowChrome() {
        val window = usableWindow ?: return
        if (toolbarHost.childCount > 0) {
            toolbarHost.getChildAt(0).visibility = if (window.heightDp < 440) View.GONE else View.VISIBLE
        }
        navigationHost.visibility = if (window.keyboardVisible) View.GONE else View.VISIBLE
    }

    private fun refresh() {
        if(busy || !SessionNavigation.require(this, requiredRole)) return
        job?.cancel(); searchJob?.cancel()
        photoJobs.forEach { it.cancel() }; photoJobs.clear()
        scaffold()
        job = lifecycleScope.launch {
            try {
                val id = selectedId
                val syncError = if(id == null) {
                    val (rows, attempts, failure) = withContext(Dispatchers.IO) {
                        val failure = try {
                            service.synchronize()
                            null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            e
                        }
                        val reports = service.list()
                        val attempts = if (deliveries) reports.filter { deliveryState(it.state) }
                            .associate { it.report.id to service.attempts(it.report.id) } else emptyMap()
                        Triple(reports, attempts, failure)
                    }
                    deliveryAttempts = attempts
                    renderList(if (deliveries) rows.filter { deliveryState(it.state) } else rows, failure == null)
                    failure
                } else {
                    val result = withContext(Dispatchers.IO) { Triple(service.detail(id), service.events(id), if(admin) service.attempts(id) else emptyList()) }
                    renderDetail(result.first, result.second, result.third)
                    null
                }
                val syncMessage = syncError?.let {
                    val nextStep = it.sessionFeedback() ?: "Pulsa Actualizar / Reintentar cuando tengas conexión."
                    "Sincronización pendiente. $nextStep"
                }
                status.setInlineFeedback(syncMessage.orEmpty(), FeedbackTone.WARNING)
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                status.setInlineFeedback(
                    e.sessionFeedback() ?: "No se pudo cargar la información. Pulsa Actualizar / Reintentar.",
                    FeedbackTone.ERROR
                )
            }
        }
    }
    /** Construye búsqueda y filtros con el catálogo actual y las categorías históricas. */
    private fun renderList(rows: List<Tracking>, syncSucceeded: Boolean = true) {
        cachedRows = rows
        emptyMyReportsConfirmed = syncSucceeded
        if (categoryFilter != "Todas" && rows.none { it.report.category == categoryFilter }) categoryFilter = "Todas"
        if (!admin && !matchesMyReportsTab(currentReportFilters().state, quickFilter)) quickFilter = 0
        val searchField = TextInputLayout(this, null, com.google.android.material.R.attr.textInputStyle).apply {
            endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
            isHintEnabled = false
            helperText = "Busca por descripción, categoría o referencia"
            setHelperTextTextAppearance(R.style.TextAppearance_GeoReport_Secondary)
            setHelperTextColor(ColorStateList.valueOf(getColor(R.color.text_secondary)))
            setStartIconDrawable(R.drawable.ic_report_search)
            setStartIconTintList(ColorStateList.valueOf(getColor(R.color.text_secondary)))
            setEndIconMinSize(dp(48))
        }
        val search = TextInputEditText(searchField.context).apply {
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            hint = "Buscar reportes"
            setTextAppearance(R.style.TextAppearance_GeoReport_Body)
            minimumHeight = geoDimen(R.dimen.geo_control_height)
            setPaddingRelative(paddingStart, dp(10), paddingEnd, dp(10))
            setText(query)
        }
        searchField.addView(search, LinearLayout.LayoutParams(-1, -2))
        reportSearch = search
        val filterButton = MaterialButton(this).apply {
            insetTop = 0
            insetBottom = 0
            applyGeoSecondaryButton()
            setIconResource(R.drawable.ic_report_filters)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            iconPadding = dp(8)
            setSingleLine(false)
            setOnClickListener { showReportFilters() }
        }
        reportFilterButton = filterButton
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        searchRow.addView(searchField, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        searchRow.addView(filterButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.END
            topMargin = dp(4)
        })
        searchRow.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            adaptReportSearchRow(searchRow, searchField, filterButton, right - left)
        }
        body.addView(searchRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val labels = when {
            deliveries -> listOf("Todos", "Entregados", "Con error")
            admin -> listOf("Pendientes", "Aprobados", "Descartados")
            else -> listOf("Todos", "En curso", "Cerrados")
        }
        val chips = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        labels.forEachIndexed { index, label ->
            chips.addView(Chip(this).apply {
                id = View.generateViewId()
                text = label
                isCheckable = true
                isChecked = quickFilter == index
                setEnsureMinTouchTargetSize(true)
                isCheckedIconVisible = false
                chipStrokeWidth = 0f
                chipBackgroundColor = android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(getColor(R.color.primary_dark), getColor(R.color.mock_panel))
                )
                setTextColor(android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(getColor(R.color.white), getColor(R.color.text_primary))
                ))
                setOnClickListener {
                    quickFilter = index
                    val selection = currentReportFilters()
                    val clearState = admin || !matchesMyReportsTab(selection.state, index)
                    applyReportFilters(if (clearState) selection.copy(state = null) else selection)
                }
            })
        }
        reportTabs = chips
        appliedFilterChips = ChipGroup(this).apply {
            chipSpacingHorizontal = dp(8)
            chipSpacingVertical = dp(8)
        }
        body.addView(appliedFilterChips, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        updateAppliedFilterChips(currentReportFilters())
        body.addView(chips)
        resultCount = text(body, "", 16f).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        results = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; body.addView(this)
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                val threshold = dp(600)
                if((right-left >= threshold) != (oldRight-oldLeft >= threshold)) post { if(selectedId == null) renderResults() }
            }
        }
        search.doAfterTextChanged {
            query = it?.toString().orEmpty(); visibleCount = 20
            searchJob?.cancel()
            searchJob = lifecycleScope.launch { delay(250); renderResults() }
        }
        renderResults()
    }

    private fun adaptReportSearchRow(row: LinearLayout, field: View, filterButton: MaterialButton, width: Int) {
        val spacing = dp(10)
        val filterWidth = filterButton.paint.measureText("Filtros (3)") + filterButton.paddingStart +
            filterButton.paddingEnd + filterButton.iconPadding + dp(24)
        val searchWidth = dp(185) * resources.configuration.fontScale
        val horizontal = width >= searchWidth + filterWidth + spacing
        val orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (row.orientation == orientation) return
        row.orientation = orientation
        field.layoutParams = if (horizontal) LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        else LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        filterButton.layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            if (horizontal) {
                gravity = Gravity.TOP
                marginStart = spacing
            } else {
                gravity = Gravity.END
                topMargin = dp(4)
            }
        }
    }

    private fun currentReportFilters() = ReportFilterSelection(
        state = ReportState.entries.firstOrNull { it.name == stateFilter },
        category = categoryFilter.takeUnless { it == "Todas" },
        ageDays = maxAgeDays,
        newest = newest
    )

    private fun applyReportFilters(selection: ReportFilterSelection) {
        stateFilter = selection.state?.name ?: "Todos"
        categoryFilter = selection.category ?: "Todas"
        maxAgeDays = selection.ageDays
        newest = selection.newest
        reportTabs.check(reportTabs.getChildAt(quickFilter).id)
        updateAppliedFilterChips(selection)
        searchJob?.cancel()
        visibleCount = 20
        renderResults()
    }

    private fun updateAppliedFilterChips(selection: ReportFilterSelection) {
        val active = selection.activeCount
        reportFilterButton.text = if (active == 0) "Filtros" else "Filtros ($active)"
        appliedFilterChips.removeAllViews()
        appliedFilterChips.visibility = if (active == 0) View.GONE else View.VISIBLE
        selection.state?.let { state ->
            addAppliedFilterChip("estado", state.reportFilterLabel()) {
                applyReportFilters(selection.copy(state = null))
            }
        }
        selection.category?.let { category ->
            addAppliedFilterChip("categoría", category) {
                applyReportFilters(selection.copy(category = null))
            }
        }
        if (selection.ageDays != 0) {
            addAppliedFilterChip("fecha", reportDateFilterLabel(selection.ageDays)) {
                applyReportFilters(selection.copy(ageDays = 0))
            }
        }
    }

    private fun addAppliedFilterChip(field: String, label: String, remove: () -> Unit) {
        val navy = getColor(R.color.text_primary)
        appliedFilterChips.addView(Chip(this).apply {
            text = label
            contentDescription = "Quitar filtro de $field ($label)"
            ellipsize = android.text.TextUtils.TruncateAt.END
            isCheckable = false
            setEnsureMinTouchTargetSize(true)
            chipStrokeWidth = 0f
            chipBackgroundColor = ColorStateList.valueOf(getColor(R.color.primary_light))
            setTextColor(navy)
            setCloseIconResource(R.drawable.ic_report_filter_close)
            closeIconTint = ColorStateList.valueOf(navy)
            isCloseIconVisible = true
            setOnClickListener { remove() }
        }, ChipGroup.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    }

    private fun showReportFilters() {
        WindowCompat.getInsetsController(window, reportSearch).hide(WindowInsetsCompat.Type.ime())
        val categories = (IncidentTypes.names + cachedRows.map { it.report.category }).distinct()
        ReportFiltersSheet(
            this,
            currentReportFilters(),
            categories,
            onResetApplied = if (admin) ::resetAdminFilters else null
        ) { selection ->
            if (!admin && !matchesMyReportsTab(selection.state, quickFilter)) quickFilter = 0
            applyReportFilters(selection)
        }.show()
    }

    private fun resetAdminFilters() {
        quickFilter = 0
        reportSearch.text?.clear()
        applyReportFilters(ReportFilterSelection())
    }

    private fun deliveryState(state: ReportState) =
        state in setOf(ReportState.APROBADO, ReportState.CANALIZADO, ReportState.RESUELTO)

    private fun deliveryFailed(row: Tracking) = row.state == ReportState.APROBADO &&
        deliveryAttempts[row.report.id]?.lastOrNull()?.contains(" · ERROR ") == true

    private fun matchesMyReportsTab(state: ReportState?, tab: Int): Boolean {
        if (state == null) return true
        val closed = state == ReportState.RECHAZADO || state == ReportState.RESUELTO
        return when (tab) {
            1 -> !closed
            2 -> closed
            else -> true
        }
    }

    private fun matchesTab(row: Tracking): Boolean {
        val pending = row.state in setOf(ReportState.ENVIADO, ReportState.EN_VALIDACION)
        return when {
            deliveries -> when (quickFilter) {
                1 -> row.receipt != null
                2 -> deliveryFailed(row)
                else -> true
            }
            admin -> when (quickFilter) {
                1 -> deliveryState(row.state)
                2 -> row.state == ReportState.RECHAZADO
                else -> pending
            }
            else -> matchesMyReportsTab(row.state, quickFilter)
        }
    }

    /** Distribuye tarjetas adaptables con resumen, icono, fecha, foto y estado. */
    private fun renderResults(append: Boolean = false) {
        if (!append) {
            photoJobs.forEach { it.cancel() }
            photoJobs.clear()
            clearListPhotos()
            results.removeAllViews()
            renderedCount = 0
            lastCardRow = null
        }
        moreButton?.let { results.removeView(it) }
        moreButton = null
        val cutoff = System.currentTimeMillis() - maxAgeDays * 86_400_000L
        val filtered = ReportFilters(query, stateFilter, categoryFilter, newest).apply(cachedRows).filter {
            ((admin && stateFilter != "Todos") || matchesTab(it)) &&
                (maxAgeDays == 0 || it.report.createdAt >= cutoff)
        }
        val page = filtered.take(visibleCount)
        resultCount.text = when {
            admin -> "${filtered.size} de ${cachedRows.size} reportes"
            page.size < filtered.size -> "Mostrando ${page.size} de ${filtered.size} reportes encontrados"
            filtered.size == 1 -> "1 reporte encontrado"
            else -> "${filtered.size} reportes encontrados"
        }
        if (filtered.isEmpty()) {
            when {
                !admin && cachedRows.isEmpty() && !emptyMyReportsConfirmed ->
                    text(results, "No hay reportes disponibles", 20f)
                cachedRows.isEmpty() -> {
                    text(results, "Aún no hay reportes", 20f)
                    text(results, "Los reportes enviados aparecerán aquí para consultar su seguimiento.")
                }
                admin -> {
                    text(results, "Sin coincidencias", 20f)
                    text(results, "Prueba otra búsqueda o limpia los filtros para ver todos los reportes.")
                }
                else -> showMyReportsNoMatches()
            }
        }
        val columns = if (results.width >= dp(600) && resources.configuration.fontScale < 1.3f) 2 else 1
        page.drop(renderedCount).forEachIndexed { offset, row ->
            val index = renderedCount + offset
            if(index % columns == 0) {
                lastCardRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false }
                results.addView(lastCardRow, LinearLayout.LayoutParams(-1,-2))
            }
            val card = MaterialCardView(this).apply {
                radius = geoDimen(R.dimen.geo_card_radius).toFloat(); cardElevation = 0f
                strokeWidth = dp(1); strokeColor = ContextCompat.getColor(this@ReportsActivity, R.color.stroke_light)
                setCardBackgroundColor(ContextCompat.getColor(this@ReportsActivity, R.color.mock_panel))
            }
            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(8))
            }
            card.addView(details)
            val cardRow = checkNotNull(lastCardRow)
            cardRow.addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply {
                bottomMargin = geoDimen(R.dimen.geo_space_12); if(columns > 1 && index % columns == 0) marginEnd = dp(16)
            })
            if(columns == 2 && index == minOf(visibleCount, filtered.size)-1 && index % 2 == 0) {
                cardRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
            card.isClickable = true
            card.isFocusable = true
            card.setOnClickListener { selectedId = row.report.id; refresh() }
            val summary = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
            details.addView(summary, LinearLayout.LayoutParams(-1, -2))
            if (row.report.photoPath != null || row.report.hasRemotePhoto) {
                val thumbnail = if ((usableWindow?.widthDp ?: 360) < 360 || resources.configuration.fontScale >= 1.3f) 64 else 94
                val image = createPhotoView(row.report, 80, summary, thumbnail)
                listPhotos += ListPhoto(row.report, image, maxOf(dp(thumbnail), dp(80)) * 2)
            }
            val metadata = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            summary.addView(metadata, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            text(metadata, "GR-${row.report.ticket}", 17f).apply {
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, 0, 0, dp(4))
            }
            val label = when {
                deliveryFailed(row) && deliveries -> "Error de envío"
                deliveries && row.receipt != null -> "Entregado"
                else -> row.state.displayLabel()
            }
            statusPill(metadata, row, label)
            text(metadata, if (deliveries) row.institution ?: "Pendiente de asignación" else row.report.category, 14f)
                .setPadding(0, dp(4), 0, 0)
            text(metadata, if (deliveries) row.receipt ?: date(row.report.createdAt) else row.report.location, 14f)
                .setPadding(0, dp(2), 0, dp(2))
            if (admin) button(details, if (deliveries) "Ver envío" else "Revisar") {
                selectedId = row.report.id
                refresh()
            }
        }
        renderedCount = page.size
        results.doOnLayout { refreshVisiblePhotos() }
        if (filtered.size > visibleCount) {
            moreButton = button(results, "Mostrar más reportes") {
                visibleCount += 20
                renderResults(append = true)
            }.apply { applyGeoSecondaryButton() }
        }
    }

    private fun showMyReportsNoMatches() {
        text(results, "No encontramos reportes con estos filtros", 20f)
        val selection = currentReportFilters()
        val action = when {
            selection.activeCount > 0 -> button(results, "Limpiar filtros") {
                applyReportFilters(ReportFilterSelection(newest = selection.newest))
            }
            query.isNotBlank() -> button(results, "Limpiar búsqueda") {
                reportSearch.text?.clear()
            }
            else -> button(results, "Ver todos los reportes") {
                quickFilter = 0
                applyReportFilters(selection)
            }
        }
        action.applyGeoSecondaryButton()
    }
    private fun statusPill(parent: LinearLayout, row: Tracking, label: String = row.state.displayLabel()) {
        val colors = when {
            row.state == ReportState.RECHAZADO || (deliveries && deliveryFailed(row)) ->
                R.color.status_red to R.color.accent_red
            deliveries && row.receipt != null -> R.color.success_light to R.color.success_green
            row.state == ReportState.CANALIZADO -> R.color.status_blue to R.color.status_on_blue
            row.state == ReportState.APROBADO || row.state == ReportState.RESUELTO ->
                R.color.success_light to R.color.success_green
            else -> R.color.mock_warning to R.color.status_on_warning
        }
        text(parent, label, 14f).applyStatusPill(colors.first, colors.second)
    }

    /** Presenta seguimiento y acciones autorizadas, incluido el estado del correo. */
    private suspend fun renderDetail(row: Tracking, events: List<ReportEvent>, attempts: List<String>) {
        val report = row.report
        body.addView(designPanel {
            addView(designText("GR-${report.ticket}", 26f))
            statusPill(this, row)
            addView(designText(report.category, 14f))
            addView(designText(date(report.createdAt), 14f))
            photo(report, 220, this)
        })
        body.addView(designPanel {
            addView(designText("Ubicación", 17f))
            addView(designText(report.location))
            addView(designText("Coordenadas: ${report.latitude ?: "sin GPS"}, ${report.longitude ?: "sin GPS"}", 14f))
            addView(designText(if (report.locationConfirmed) "Ubicación confirmada por el ciudadano" else "Ubicación aproximada", 14f))
        })
        body.addView(designPanel {
            addView(designText("Descripción", 17f))
            if (report.description.isNotBlank()) addView(designText(report.description))
            addView(designText("Referencia: ${report.id}", 14f))
        })
        if(admin) {
            val management = panel(body)
            text(management, "Gestionar incidencia", 22f)
            text(management, "Remitente: ${report.userEmail}", 14f)
            text(management, "Siguiente acción", 16f)
            when(row.state) {
                ReportState.ENVIADO -> button(management, "Iniciar revisión") { update(report.id, ReportState.EN_VALIDACION) }
                ReportState.EN_VALIDACION -> {
                    button(management, "Aprobar reporte") { update(report.id, ReportState.APROBADO) }
                    button(management, "Rechazar con motivo") { reject(report.id) }.apply {
                        applyGeoSecondaryButton()
                        setTextColor(ContextCompat.getColor(this@ReportsActivity, R.color.accent_red))
                    }
                }
                ReportState.APROBADO -> button(management, "Enviar a institución simulada") { credentials(row) }
                ReportState.CANALIZADO -> button(management, "Marcar como resuelto") { update(report.id, ReportState.RESUELTO) }
                else -> text(management, "Este reporte ya no tiene acciones pendientes.", 14f)
            }
            val visibility = withContext(Dispatchers.IO) { service.visibility(report.id) }
            text(management, "Visibilidad en realidad aumentada", 20f)
            text(management, if(visibility.enabled) "Visible para otras cuentas de esta instalación" else "No compartido", 14f)
            if(row.state in listOf(ReportState.APROBADO, ReportState.CANALIZADO)) {
                button(management, if(visibility.enabled) "Editar resumen público" else "Autorizar publicación en RA") { share(report.id, visibility.description) }.applyGeoSecondaryButton()
            }
            if(visibility.enabled) button(management, "Retirar autorización de RA") { perform({ service.setSharedVisibility(report.id, false) }) }.applyGeoSecondaryButton()
        }
        body.addView(designPanel {
            addView(designText("Entidad", 17f))
            addView(designText(row.institution ?: "Pendiente de asignación", 14f))
        })
        if (row.receipt != null) body.addView(designPanel(R.color.success_light) {
            addView(designText("Recibido por la entidad", 17f))
            addView(designText("Comprobante: ${row.receipt}\nRecepción: ${row.receivedAt}", 14f))
        })
        if(admin) when(row.state) {
            ReportState.ENVIADO -> button(body, "Iniciar revisión") { update(report.id, ReportState.EN_VALIDACION) }
            ReportState.EN_VALIDACION -> {
                button(body, "Comparar reportes") { compareReports(row) }.applyGeoSecondaryButton()
                val actions = LinearLayout(this)
                body.addView(actions, LinearLayout.LayoutParams(-1, -2))
                button(actions, "Aprobar") { update(report.id, ReportState.APROBADO) }.layoutParams =
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) }
                button(actions, "Descartar") { reject(row) }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    applyGeoSecondaryButton()
                    setTextColor(ContextCompat.getColor(this@ReportsActivity, R.color.accent_red))
                }
            }
            ReportState.APROBADO -> button(body, "Enviar a institución simulada") { sendToInstitution(row) }
            ReportState.CANALIZADO -> button(body, "Marcar como resuelto") { update(report.id, ReportState.RESUELTO) }
            else -> Unit
        }
        if(admin) {
            text(body, "Notificación por correo", 20f)
            val notification = text(body, "").apply { setInlineFeedback("Consulta el estado de la notificación.") }
            button(body, "Consultar decisión y correo") {
                var value: org.json.JSONObject? = null
                perform({ value = service.notification(report.id) }) {
                    notification.showNotificationStatus(value!!)
                    // Recupera también decisiones que se guardaron antes de una desconexión.
                    if(row.state == ReportState.EN_VALIDACION && value!!.has("id")) refresh()
                }
            }.applyGeoSecondaryButton()
            button(body, "Reintentar correo fallido") {
                var value: org.json.JSONObject? = null
                perform({ value = service.retryNotification(report.id) }) { notification.showNotificationStatus(value!!) }
            }.applyGeoSecondaryButton()
            if(ModerationClient.connected(UserStore(this).getSessionEmail().orEmpty())) {
                val remote = withContext(Dispatchers.IO) { runCatching { service.notification(report.id) } }
                remote.onSuccess { notification.showNotificationStatus(it) }.onFailure {
                    if (it is CancellationException) throw it
                    notification.setInlineFeedback("No se pudo consultar el estado del correo.", FeedbackTone.ERROR)
                }
            }
        }
        text(body, "Seguimiento", 20f)
        events.forEach { event ->
            body.addView(designPanel {
                val state = ReportState.entries.firstOrNull { it.name == event.to }?.displayLabel() ?: event.to
                addView(designText(state, 17f).apply {
                    setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_check_circle, 0, 0, 0)
                    compoundDrawableTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.primary_dark))
                    compoundDrawablePadding = geoDimen(R.dimen.geo_space_8)
                })
                addView(designText("${date(event.at)} · ${if (admin) event.actor else if (event.from == "—") "Tú" else "Administración"}", 14f))
                if (event.note.isNotBlank()) addView(designText(event.note, 14f))
            })
        }
        if (attempts.isNotEmpty()) {
            text(body, "Historial de envíos", 20f)
            attempts.forEach { attempt ->
                val parts = attempt.split(" · ", limit = 3)
                val outcome = parts.getOrNull(2).orEmpty()
                val (label, tone) = when {
                    outcome == "INICIADO" -> "Envío iniciado" to FeedbackTone.INFO
                    outcome.startsWith("RECIBIDO ") ->
                        "Recepción confirmada · ${outcome.removePrefix("RECIBIDO ")}" to FeedbackTone.SUCCESS
                    outcome.startsWith("ERROR ") -> "Envío sin confirmar" to FeedbackTone.ERROR
                    else -> "Resultado no disponible" to FeedbackTone.WARNING
                }
                text(body, "").setInlineFeedback((parts.take(2) + label).joinToString(" · "), tone)
            }
        }
    }
    /** Explica la aceptación del proveedor sin presentarla como entrega al destinatario. */
    private fun TextView.showNotificationStatus(value: org.json.JSONObject) {
        when (value.optString("notification")) {
            "aceptada" -> setInlineFeedback("Se aceptó el correo para envío. Entrega pendiente de confirmar.", FeedbackTone.SUCCESS)
            "pendiente" -> setInlineFeedback("Correo pendiente", FeedbackTone.WARNING)
            "fallida" -> {
                val message = if (value.optString("error") == "Proveedor rechazó la solicitud; revisar configuración") {
                    "No se pudo enviar el correo. Revisa la configuración de correo antes de reintentar."
                } else "No se pudo confirmar el envío del correo."
                setInlineFeedback(message, FeedbackTone.ERROR)
            }
            else -> setInlineFeedback("Sin decisión de aprobación o rechazo")
        }
    }
    /** Solicita una credencial personal de servidor y la mantiene solo durante la sesión. */
    private fun serverCredentials() {
        val input = TextInputEditText(this).apply {
            hint = "Credencial personal de servidor"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        geoAlertDialog().setTitle("Conectar servidor")
            .setMessage("Usa la credencial de tu cuenta provisionada por el operador. Los ciudadanos sincronizan sus reportes; el servidor autoriza las decisiones del administrador.")
            .setView(dialogField(input)).setNegativeButton("Cancelar", null)
            .setPositiveButton("Conectar") { _, _ ->
                val secret = input.text.toString().trim(); input.text?.clear()
                perform({ service.connectServer(secret) }, credentials = true)
            }.show()
    }
    private fun share(id: String, current: String) {
        val input = TextInputEditText(this).apply {
            hint = "Resumen público"; contentDescription = hint
            minLines = 3; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            filters = arrayOf(android.text.InputFilter.LengthFilter(1000)); setText(current)
        }
        val field = dialogField(input)
        val dialog = geoAlertDialog(FeedbackTone.WARNING).setTitle("Autorizar consulta compartida")
            .setMessage("Redacta un resumen público sin nombres, correos, teléfonos ni otros datos personales. Se compartirán categoría, resumen, fecha, estado y coordenadas con las cuentas de esta instalación. La descripción privada y las fotos no se comparten.")
            .setView(field).setNegativeButton("Cancelar", null).setPositiveButton("Autorizar", null).create()
        dialog.setOnShowListener { dialog.getButton(-1).setOnClickListener {
            if (input.text.isNullOrBlank()) {
                field.error = "Escribe el resumen público"
                input.requestFocus()
            }
            else { perform({ service.setSharedVisibility(id, true, input.text.toString()) }); dialog.dismiss() }
        } }
        dialog.show()
    }
    private fun createPhotoView(report: IncidentReport, height: Int, parent: LinearLayout, width: Int?) =
        ImageView(this).apply {
            contentDescription = "Fotografía de ${report.category}"
            scaleType = if (width == null) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            background = roundedSurface(R.color.mock_panel, 8)
            clipToOutline = true
            parent.addView(this, LinearLayout.LayoutParams(width?.let { dp(it) } ?: -1, dp(height)))
        }

    private suspend fun loadPhoto(report: IncidentReport, maxEdge: Int) = withContext(Dispatchers.IO) {
        runCatching {
            val storage = PhotoStorage(this@ReportsActivity)
            service.photoFile(report)?.let { storage.preview(it, maxEdge) }
        }.getOrNull()
    }

    private fun refreshVisiblePhotos() {
        for (entry in listPhotos) {
            if (entry.image.getGlobalVisibleRect(visibleRect)) {
                if (entry.job != null || entry.image.drawable != null) continue
                entry.job = lifecycleScope.launch {
                    val bitmap = loadPhoto(entry.report, entry.edge)
                    if (bitmap == null) entry.image.visibility = View.GONE else entry.image.setImageBitmap(bitmap)
                }
            } else {
                entry.job?.cancel()
                entry.job = null
                if (entry.image.drawable != null) entry.image.setImageDrawable(null)
            }
        }
    }

    private fun clearListPhotos() {
        listPhotos.forEach { it.job?.cancel(); it.image.setImageDrawable(null) }
        listPhotos.clear()
    }

    private fun photo(report: IncidentReport, height: Int, parent: LinearLayout = body, width: Int? = null) {
        val image = createPhotoView(report, height, parent, width)
        photoJobs.removeAll { it.isCompleted }
        photoJobs += lifecycleScope.launch {
            val bitmap = loadPhoto(report, 1280)
            if (bitmap == null) image.visibility = View.GONE else image.setImageBitmap(bitmap)
        }
    }

    private fun perform(
        action: () -> Unit,
        credentials: Boolean = false,
        done: () -> Unit = { refresh(); content.showFeedback("Cambios guardados", FeedbackTone.SUCCESS, navigationHost) }
    ) {
        if(busy) return
        busy = true
        status.setInlineFeedback("Procesando…")
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                busy = false
                status.setInlineFeedback("")
                done()
            }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                busy = false
                status.setInlineFeedback(reportActionFeedback(e, credentials), FeedbackTone.ERROR)
            }
            finally { busy = false }
        }
    }

    private fun reportActionFeedback(error: Exception, credentials: Boolean): String {
        if (credentials && error is ServerException && error.status == 401) {
            return "La credencial no es válida. Revísala e inténtalo de nuevo."
        }
        error.sessionFeedback()?.let { return it }
        return when (val message = error.message.orEmpty()) {
            "La cuenta del servidor no corresponde a esta sesión" -> "Usa la credencial de la cuenta con la que iniciaste sesión."
            "El autor debe sincronizar primero el reporte con su cuenta de servidor" ->
                "El autor debe sincronizar el reporte antes de que puedas tomar una decisión."
            "Ya existe una decisión distinta; consulta el estado del servidor" ->
                "Ya hay una decisión para este reporte. Pulsa Consultar decisión y correo."
            "Envío incierto: requiere conciliación con el proveedor; no se reenviará para evitar duplicados" ->
                "Verifica el envío con el proveedor de correo. El reintento está bloqueado para evitar duplicados."
            "Indica el motivo del rechazo" -> "Indica el motivo del rechazo."
            "Decisión inválida" -> "Si escribiste un motivo, usa un máximo de 2000 caracteres. Actualiza el reporte antes de reintentar."
            "Sin evento de decisión" -> "Aún no hay una decisión para este reporte."
            "Solo se envían reportes aprobados" -> "Solo puedes enviar reportes aprobados."
            "Institución incompatible" -> "Elige una institución que atienda esta categoría."
            "El reporte no tiene coordenadas confirmadas" -> "El reporte necesita una ubicación confirmada para poder enviarse."
            "El reporte no tiene coordenadas válidas" -> "El reporte necesita una ubicación válida para poder compartirse."
            "El reporte no tiene descripción" -> "El reporte necesita una descripción para poder enviarse."
            "Escribe una descripción pública de hasta 1000 caracteres" -> "Escribe un resumen público de hasta 1000 caracteres."
            "Solo se comparten reportes aprobados o canalizados" -> "Solo puedes compartir reportes aprobados o derivados."
            "Reporte no disponible para esta sesión", "Reporte no disponible" -> "Este reporte no está disponible para tu cuenta."
            "Fotografía no disponible" -> "El reporte necesita una fotografía disponible. Actualiza el reporte y vuelve a intentarlo."
            "Comprobante incompleto" -> "No se pudo confirmar la recepción. Reintenta con la misma institución."
            "No autorizado", "Operación exclusiva del administrador" -> "Tu cuenta no tiene permiso para realizar esta acción."
            else -> when {
                message.startsWith("Reintenta con el destinatario original:") ->
                    "Reintenta el envío con la misma institución del primer intento."
                message.startsWith("Transición no permitida:") ->
                    "Esta acción no está disponible para el estado actual. Actualiza el reporte."
                message.startsWith("API de demostración: HTTP ") ->
                    "No se pudo completar la solicitud. Revisa la conexión, la credencial y los datos del reporte."
                else -> error.connectionFeedback("No se pudo completar la acción. Inténtalo de nuevo.")
            }
        }
    }
    private fun update(id: String, next: ReportState, note: String = "") = perform({ service.transition(id, next, note) })
    private fun dialogField(input: TextInputEditText): TextInputLayout =
        TextInputLayout(this, null, com.google.android.material.R.attr.textInputStyle).apply {
            hint = input.hint
            input.hint = null
            setPadding(dp(24), dp(8), dp(24), dp(8))
            addView(input, LinearLayout.LayoutParams(-1, -2))
            input.doAfterTextChanged { if (error != null) error = null }
        }
    private fun compareReports(current: Tracking) {
        var candidates = emptyList<Tracking>()
        perform({
            candidates = service.list().filter {
                it.report.id != current.report.id && it.report.category == current.report.category &&
                    it.state != ReportState.RECHAZADO
            }.sortedByDescending { it.report.createdAt }
        }) {
            if (candidates.isEmpty()) {
                content.showFeedback("No hay otros reportes de esta categoría para comparar", FeedbackTone.INFO, navigationHost)
                return@perform
            }
            val labels = candidates.map { "GR-${it.report.ticket} · ${it.report.location}" }.toTypedArray()
            MaterialAlertDialogBuilder(this).setTitle("Seleccionar reporte para comparar")
                .setItems(labels) { _, index -> showComparison(current, candidates[index]) }
                .setNegativeButton("Cancelar", null).show()
        }
    }

    private fun showComparison(current: Tracking, candidate: Tracking) {
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        text(form, "Posible duplicado", 26f)
        text(form, "").setInlineFeedback("Revisa antes de decidir", FeedbackTone.WARNING)
        listOf("Reporte en revisión" to current, "Reporte existente" to candidate).forEach { (label, row) ->
            form.addView(designPanel {
                addView(designText(label, 14f))
                addView(designText("GR-${row.report.ticket}", 20f))
                photo(row.report, 112, this)
                addView(designText(row.report.location, 14f))
                addView(designText(date(row.report.createdAt), 14f))
            })
        }
        val first = current.report
        val second = candidate.report
        if (first.latitude != null && first.longitude != null && second.latitude != null && second.longitude != null &&
            GeoProjection.validCoordinates(first.latitude, first.longitude) &&
            GeoProjection.validCoordinates(second.latitude, second.longitude)) {
            val distance = FloatArray(1)
            android.location.Location.distanceBetween(first.latitude, first.longitude, second.latitude, second.longitude, distance)
            form.addView(designPanel(R.color.primary_light) {
                addView(designText("Distancia entre reportes: %.0f m".format(distance[0]), 14f))
            })
        }
        button(form, "Mantener reporte") { dialog.dismiss() }
        button(form, "Revisar descarte") { dialog.dismiss(); reject(current) }.applyGeoSecondaryButton()
        dialog.setContentView(ScrollView(this).apply { addView(form) })
        dialog.show()
    }

    private fun reject(row: Tracking) {
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        text(form, "Descartar reporte", 26f)
        form.addView(designPanel {
            addView(designText("GR-${row.report.ticket}", 20f))
            addView(designText(row.report.location, 14f))
            addView(designText(date(row.report.createdAt), 14f))
        })
        val input = TextInputEditText(this).apply {
            hint = "Motivo del descarte"
            minLines = 2
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val field = dialogField(input)
        form.addView(field)
        text(form, "").setInlineFeedback("El reporte se conservará en el historial como descartado.")
        button(form, "Confirmar descarte") {
            if (input.text.isNullOrBlank()) {
                field.error = "Indica el motivo"
                input.requestFocus()
            } else {
                update(row.report.id, ReportState.RECHAZADO, input.text.toString())
                dialog.dismiss()
            }
        }.applyGeoDestructiveButton()
        button(form, "Cancelar") { dialog.dismiss() }.applyGeoSecondaryButton()
        dialog.setContentView(ScrollView(this).apply { addView(form) })
        dialog.show()
    }

    private fun sendToInstitution(row: Tracking) {
        var client: InstitutionClient? = null
        var institutions = emptyList<Institution>()
        perform({
            val authenticated = service.institutionClient(this)
            client = authenticated
            institutions = service.institutions(authenticated).filter { row.report.category in it.categories }
        }) {
            if (institutions.isEmpty()) {
                status.setInlineFeedback("No hay instituciones disponibles para esta categoría.", FeedbackTone.WARNING)
                return@perform
            }
            MaterialAlertDialogBuilder(this).setTitle("Instituciones de DEMOSTRACIÓN")
                .setItems(institutions.map { it.name }.toTypedArray()) { _, which ->
                    val institution = institutions[which]
                    geoAlertDialog(FeedbackTone.INFO).setTitle("Confirmar envío")
                        .setMessage("Se compartirá descripción, coordenadas y una copia de la fotografía con ${institution.name}. No se enviarán nombre ni contacto.")
                        .setNegativeButton("Cancelar", null)
                        .setPositiveButton("Enviar") { _, _ ->
                            perform({ service.send(row.report.id, institution, checkNotNull(client)) })
                        }.show()
                }.setNegativeButton("Cancelar", null).show()
        }
    }
    private fun date(value: Long) = DateFormat.getDateTimeInstance().format(Date(value))
}
