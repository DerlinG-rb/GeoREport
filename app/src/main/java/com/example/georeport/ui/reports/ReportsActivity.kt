package com.example.georeport.ui.reports

import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.activity.OnBackPressedCallback
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.doOnLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.MaterialAutoCompleteTextView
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
                    "Sincronizar reportes" -> perform({ service.synchronize() })
                    "Cerrar sesión" -> MaterialAlertDialogBuilder(this@ReportsActivity)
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
        status = text(content, "Cargando…")
        status.accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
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
                if(id == null) {
                    val (rows, attempts) = withContext(Dispatchers.IO) {
                        val reports = service.list()
                        reports to if (deliveries) reports.filter { deliveryState(it.state) }
                            .associate { it.report.id to service.attempts(it.report.id) } else emptyMap()
                    }
                    deliveryAttempts = attempts
                    renderList(if (deliveries) rows.filter { deliveryState(it.state) } else rows)
                } else {
                    val result = withContext(Dispatchers.IO) { Triple(service.detail(id), service.events(id), if(admin) service.attempts(id) else emptyList()) }
                    renderDetail(result.first, result.second, result.third)
                }
                status.text = ""; status.visibility = View.GONE
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) { status.text = "${e.message}. Pulsa Actualizar / Reintentar." }
        }
    }
    private fun select(parent: LinearLayout, label: String, values: List<String>, current: String, change: (String) -> Unit) {
        val field = TextInputLayout(this, null, com.google.android.material.R.attr.textInputStyle).apply {
            hint = label
            endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
        }
        val names = values.map { value -> ReportState.entries.firstOrNull { it.name == value }?.displayLabel() ?: value }
        val dropdown = MaterialAutoCompleteTextView(field.context).apply {
            inputType = InputType.TYPE_NULL
            setSimpleItems(names.toTypedArray())
            setText(names[values.indexOf(current).coerceAtLeast(0)], false)
            setOnItemClickListener { _, _, position, _ -> change(values[position]) }
        }
        field.addView(dropdown, LinearLayout.LayoutParams(-1, -2))
        parent.addView(field, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }
    /** Construye búsqueda y filtros con el catálogo actual y las categorías históricas. */
    private fun renderList(rows: List<Tracking>) {
        cachedRows = rows
        if (categoryFilter != "Todas" && rows.none { it.report.category == categoryFilter }) categoryFilter = "Todas"
        val searchField = TextInputLayout(this, null, com.google.android.material.R.attr.textInputStyle).apply {
            hint = "Buscar reportes"
            helperText = "Descripción, ubicación, categoría o referencia"
            endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
        }
        val search = TextInputEditText(searchField.context).apply {
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            setText(query)
        }
        searchField.addView(search, LinearLayout.LayoutParams(-1, -2))
        val searchRow = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        body.addView(searchRow, LinearLayout.LayoutParams(-1, -2))
        searchRow.addView(searchField, LinearLayout.LayoutParams(0, -2, 1f))
        searchRow.addView(MaterialButton(this).apply {
            text = "Filtros"
            setOnClickListener { showFilters() }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        val labels = when {
            deliveries -> listOf("Todos", "Entregados", "Con error")
            admin -> listOf("Pendientes", "Aprobados", "Descartados")
            else -> listOf("Todos", "En curso", "Cerrados")
        }
        val chips = com.google.android.material.chip.ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        labels.forEachIndexed { index, label ->
            chips.addView(com.google.android.material.chip.Chip(this).apply {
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
                    stateFilter = "Todos"
                    visibleCount = 20
                    renderResults()
                }
            })
        }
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
    private fun showFilters() {
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(20))
        }
        text(form, "Filtros", 26f)
        var nextState = stateFilter
        var nextCategory = categoryFilter
        var nextNewest = newest
        var nextAge = maxAgeDays
        select(form, "Estado", listOf("Todos") + ReportState.entries.map { it.name }, stateFilter) { nextState = it }
        select(form, "Categoría", listOf("Todas") + (IncidentTypes.names + cachedRows.map { it.report.category }).distinct(),
            categoryFilter) { nextCategory = it }
        val periods = listOf("Cualquier fecha", "Últimos 7 días", "Últimos 30 días")
        val days = listOf(0, 7, 30)
        select(form, "Fecha", periods, periods[days.indexOf(maxAgeDays)]) { nextAge = days[periods.indexOf(it)] }
        select(form, "Orden", listOf("Más recientes", "Más antiguos"), if (newest) "Más recientes" else "Más antiguos") {
            nextNewest = it == "Más recientes"
        }
        button(form, "Aplicar") {
            stateFilter = nextState
            categoryFilter = nextCategory
            newest = nextNewest
            maxAgeDays = nextAge
            visibleCount = 20
            dialog.dismiss()
            renderResults()
        }
        button(form, "Restablecer") {
            stateFilter = "Todos"
            categoryFilter = "Todas"
            newest = true
            maxAgeDays = 0
            quickFilter = 0
            query = ""
            visibleCount = 20
            dialog.dismiss()
            searchJob?.cancel()
            body.removeAllViews()
            renderList(cachedRows)
        }.applyGeoSecondaryButton()
        dialog.setContentView(ScrollView(this).apply { addView(form) })
        dialog.show()
    }

    private fun deliveryState(state: ReportState) =
        state in setOf(ReportState.APROBADO, ReportState.CANALIZADO, ReportState.RESUELTO)

    private fun deliveryFailed(row: Tracking) = row.state == ReportState.APROBADO &&
        deliveryAttempts[row.report.id]?.lastOrNull()?.contains(" · ERROR ") == true

    private fun matchesTab(row: Tracking): Boolean {
        val closed = row.state in setOf(ReportState.RECHAZADO, ReportState.RESUELTO)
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
            else -> when (quickFilter) {
                1 -> !closed
                2 -> closed
                else -> true
            }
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
            (stateFilter != "Todos" || matchesTab(it)) && (maxAgeDays == 0 || it.report.createdAt >= cutoff)
        }
        resultCount.text = "${filtered.size} de ${cachedRows.size} reportes"
        if (filtered.isEmpty()) {
            text(results, if (cachedRows.isEmpty()) "Aún no hay reportes" else "Sin coincidencias", 20f)
            text(results, if (cachedRows.isEmpty()) "Los reportes enviados aparecerán aquí para consultar su seguimiento." else "Prueba otra búsqueda o limpia los filtros para ver todos los reportes.")
        }
        val columns = if (results.width >= dp(600) && resources.configuration.fontScale < 1.3f) 2 else 1
        val page = filtered.take(visibleCount)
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
            if (!row.report.photoPath.isNullOrBlank()) {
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
            text(body, "Remitente: ${report.userEmail}")
            val visibility = withContext(Dispatchers.IO) { service.visibility(report.id) }
            text(body, "Consulta compartida en RA: ${if(visibility.enabled) "autorizada" else "desactivada"}")
            if(row.state in listOf(ReportState.APROBADO, ReportState.CANALIZADO)) {
                button(body, if(visibility.enabled) "Editar descripción pública" else "Autorizar consulta compartida en RA") { share(report.id, visibility.description) }
            }
            if(visibility.enabled) button(body, "Retirar autorización de RA") { perform({ service.setSharedVisibility(report.id, false) }) }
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
            val notification = text(body, "Consulta el estado guardado en el servidor")
            button(body, "Consultar decisión y correo") {
                var value: org.json.JSONObject? = null
                perform({ value = service.notification(report.id) }) {
                    notification.text = notificationLabel(value!!)
                    // Recupera también decisiones que se guardaron antes de una desconexión.
                    if(row.state == ReportState.EN_VALIDACION && value!!.has("id")) refresh()
                }
            }.applyGeoSecondaryButton()
            button(body, "Reintentar correo fallido") {
                var value: org.json.JSONObject? = null
                perform({ value = service.retryNotification(report.id) }) { notification.text = notificationLabel(value!!) }
            }.applyGeoSecondaryButton()
            if(ModerationClient.connected(UserStore(this).getSessionEmail().orEmpty())) {
                val remote = withContext(Dispatchers.IO) { runCatching { service.notification(report.id) } }
                notification.text = remote.fold({ notificationLabel(it) }, { it.message ?: "Estado no disponible" })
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
        if(attempts.isNotEmpty()) { text(body, "Diagnóstico de envíos", 20f); attempts.forEach { text(body, it) } }
    }
    /** Explica la aceptación del proveedor sin presentarla como entrega al destinatario. */
    private fun notificationLabel(value: org.json.JSONObject): String = when(value.optString("notification")) {
        "aceptada" -> "Aceptada por el proveedor · entrega no confirmada"
        "pendiente" -> "Correo pendiente"
        "fallida" -> value.optString("error", "Notificación fallida")
        else -> "Sin decisión de aprobación o rechazo"
    }
    /** Solicita una credencial personal de servidor y la mantiene solo durante la sesión. */
    private fun serverCredentials() {
        val input = TextInputEditText(this).apply {
            hint = "Credencial personal de servidor"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        MaterialAlertDialogBuilder(this).setTitle("Conectar servidor")
            .setMessage("Usa la credencial de tu cuenta provisionada por el operador. Los ciudadanos sincronizan sus reportes; el servidor autoriza las decisiones del administrador.")
            .setView(dialogField(input)).setNegativeButton("Cancelar", null)
            .setPositiveButton("Conectar") { _, _ ->
                val secret = input.text.toString().trim(); input.text?.clear()
                perform({ service.connectServer(secret) })
            }.show()
    }
    private fun share(id: String, current: String) {
        val input = TextInputEditText(this).apply {
            hint = "Descripción pública sin datos personales"; contentDescription = hint
            minLines = 3; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            filters = arrayOf(android.text.InputFilter.LengthFilter(1000)); setText(current)
        }
        val dialog = MaterialAlertDialogBuilder(this).setTitle("Autorizar consulta compartida")
            .setMessage("Redacta un resumen público sin nombres, correos, teléfonos ni otros datos personales. Se compartirán categoría, resumen, fecha, estado y coordenadas con las cuentas de esta instalación. La descripción privada y las fotos no se comparten.")
            .setView(dialogField(input)).setNegativeButton("Cancelar", null).setPositiveButton("Autorizar", null).create()
        dialog.setOnShowListener { dialog.getButton(-1).setOnClickListener {
            if(input.text.isNullOrBlank()) input.error = "Escribe el resumen público"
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
            storage.resolve(report.photoPath)?.let { storage.preview(it, maxEdge) }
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

    private fun perform(action: () -> Unit, done: () -> Unit = { refresh(); content.showFeedback("Cambios guardados") }) {
        if(busy) return
        busy = true; status.visibility = View.VISIBLE; status.text = "Procesando…"
        lifecycleScope.launch {
            try { withContext(Dispatchers.IO) { action() }; busy = false; done() }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { busy = false; status.text = "${e.message}. Puedes reintentar la acción." }
            finally { busy = false }
        }
    }
    private fun update(id: String, next: ReportState, note: String = "") = perform({ service.transition(id, next, note) })
    private fun dialogField(input: TextInputEditText): LinearLayout {
        val field = TextInputLayout(this, null, com.google.android.material.R.attr.textInputStyle).apply {
            hint = input.hint; input.hint = null
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        return LinearLayout(this).apply {
            setPadding(dp(24), dp(8), dp(24), dp(8))
            addView(field, LinearLayout.LayoutParams(-1, -2))
        }
    }
    private fun compareReports(current: Tracking) {
        var candidates = emptyList<Tracking>()
        perform({
            candidates = service.list().filter {
                it.report.id != current.report.id && it.report.category == current.report.category &&
                    it.state != ReportState.RECHAZADO
            }.sortedByDescending { it.report.createdAt }
        }) {
            status.visibility = View.GONE
            if (candidates.isEmpty()) {
                content.showFeedback("No hay otros reportes de esta categoría para comparar")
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
        form.addView(designPanel(R.color.mock_warning) { addView(designText("Revisa antes de decidir", 17f)) })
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
        form.addView(dialogField(input))
        form.addView(designPanel(R.color.primary_light) {
            addView(designText("El reporte se conservará en el historial como descartado.", 14f))
        })
        button(form, "Confirmar descarte") {
            if (input.text.isNullOrBlank()) input.error = "Indica el motivo"
            else {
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
            status.text = "Selecciona una institución compatible"
            if (institutions.isEmpty()) { status.text = "No hay instituciones compatibles"; return@perform }
            MaterialAlertDialogBuilder(this).setTitle("Instituciones de DEMOSTRACIÓN")
                .setItems(institutions.map { it.name }.toTypedArray()) { _, which ->
                    val institution = institutions[which]
                    MaterialAlertDialogBuilder(this).setTitle("Confirmar envío")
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
