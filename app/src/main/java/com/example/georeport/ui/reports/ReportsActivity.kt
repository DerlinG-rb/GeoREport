package com.example.georeport.ui.reports

import android.content.ActivityNotFoundException
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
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
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton
import kotlinx.coroutines.*
import java.util.Date
import java.util.Locale
import java.text.DateFormat
import java.text.SimpleDateFormat

class ReportsActivity : AppCompatActivity() {
    private val service by lazy { ReportService(this) }
    private var adminSection = 1
    private val deliveries get() = adminSection == 2
    private val documents get() = adminSection == DOCUMENTS_TAB
    private var quickFilter = 0
    private var maxAgeDays = 0
    private var deliveryAttempts = emptyMap<String, List<String>>()
    private lateinit var navigationHost: LinearLayout
    private var usableWindow: UsableWindow? = null
    private lateinit var toolbarHost: LinearLayout
    private lateinit var content: LinearLayout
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
    private var listScrollY = 0
    private data class ListPhoto(val report: IncidentReport, val image: ImageView, val edge: Int, var job: Job? = null)
    private val listPhotos = mutableListOf<ListPhoto>()
    private val visibleRect = android.graphics.Rect()
    private var renderedCount = 0
    private var moreButton: View? = null
    private var lastCardRow: LinearLayout? = null
    private var searchJob: Job? = null
    private val photoJobs = mutableListOf<Job>()
    private var job: Job? = null
    private var exportJob: Job? = null
    private var pendingPdfSelection: ReportRegisterSelection? = null
    private var busy = false
    private val admin get() = intent.getBooleanExtra("admin", false)
    private val requiredRole get() = if(admin) Role.ADMINISTRADOR else Role.CIUDADANO
    private val monthlyReportDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null && admin && SessionNavigation.require(this, Role.ADMINISTRADOR)) saveMonthlyReport(uri)
    }
    private val reportPdfDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val selection = pendingPdfSelection
        pendingPdfSelection = null
        if (uri != null && selection != null && admin && SessionNavigation.require(this, Role.ADMINISTRADOR)) {
            saveReportPdf(uri, selection)
        }
    }

    /** Construye la pantalla y restaura el estado de presentación. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (admin) {
            val initial = intent.getIntExtra("adminDestination", if (intent.getBooleanExtra("deliveries", false)) 2 else 1)
            adminSection = savedInstanceState?.getInt("adminDestination", initial) ?: initial
        }
        quickFilter = savedInstanceState?.getInt("quickFilter") ?: 0
        maxAgeDays = savedInstanceState?.getInt("maxAgeDays") ?: 0
        selectedId = savedInstanceState?.getString("report") ?: intent.getStringExtra("report")
        stateFilter = savedInstanceState?.getString("state") ?: "Todos"
        categoryFilter = savedInstanceState?.getString("category") ?: "Todas"
        listScrollY = savedInstanceState?.getInt("listScrollY") ?: 0
        visibleCount = savedInstanceState?.getInt("visibleCount") ?: 20
        query = savedInstanceState?.getString("query") ?: ""
        newest = savedInstanceState?.getBoolean("newest", true) ?: true
        pendingPdfSelection = savedInstanceState?.getString("pdfFilter")?.let { filter ->
            ReportRegisterSelection(ReportRegisterFilter.valueOf(filter), savedInstanceState.getBoolean("pdfRecent"))
        }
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
            /** Regresa desde Documentos o desde un detalle al listado de reportes correspondiente. */
            override fun handleOnBackPressed() {
                if (busy) return
                when {
                    documents -> openAdminSection(1)
                    selectedId == null -> finish()
                    else -> { selectedId = null; refresh() }
                }
            }
        })
    }
    /** Conserva el reporte abierto, los filtros y la posición de la lista. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("adminDestination", adminSection)
        outState.putInt("listScrollY", if (admin && selectedId == null && !documents) reportScroll.scrollY else listScrollY)
        outState.putInt("visibleCount", visibleCount)
        outState.putInt("quickFilter", quickFilter)
        outState.putInt("maxAgeDays", maxAgeDays)
        pendingPdfSelection?.let { selection ->
            outState.putString("pdfFilter", selection.filter.name)
            outState.putBoolean("pdfRecent", selection.last30Days)
        }
        outState.putString("report", selectedId); outState.putString("state", stateFilter)
        outState.putString("category", categoryFilter); outState.putBoolean("newest", newest); outState.putString("query", query)
    }
    /** Comprueba el rol requerido y actualiza la bandeja o el detalle al volver a la pantalla. */
    override fun onResume() { super.onResume(); if(SessionNavigation.require(this, requiredRole)) refresh() }
    /** Añade al contenedor un texto con el estilo y tamaño indicados. */
    private fun text(parent: LinearLayout, value: String, size: Float = 16f) = TextView(this).apply {
        text = value; applyGeoText(size); parent.addView(this)
    }
    /** Añade un título y lo identifica como encabezado para los servicios de accesibilidad. */
    private fun heading(parent: LinearLayout, title: String, size: Float = 20f) =
        text(parent, title, size).apply { ViewCompat.setAccessibilityHeading(this, true) }

    /** Añade un botón Material que ejecuta su acción cuando no hay otra operación en curso. */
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
                documents -> "Documentos"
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
                onBackPressedDispatcher.onBackPressed()
            }
            val refreshLabel = if (admin) "Actualizar" else "Actualizar / Reintentar"
            menu.add(refreshLabel).setIcon(R.drawable.ic_refresh)
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM)
            menu.add("Incidencias cercanas")
            if (!admin) menu.add("Conectar servidor")
            if (!admin) menu.add("Sincronizar reportes")
            menu.add("Cerrar sesión")
            setOnMenuItemClickListener { item ->
                if (!busy) when (item.title.toString()) {
                    refreshLabel -> refresh(reloadDecision = admin && selectedId != null)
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
        toolbarHost.addView(brandRow().apply {
            if (admin) importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        toolbarHost.addView(toolbar, LinearLayout.LayoutParams(-1, -2))
        navigationHost.removeAllViews()
        navigationHost.addView(reportNavigation(admin, if (admin) adminSection else 2) { tab ->
            if (!busy) when {
                tab == 3 -> {
                    if (admin && selectedId == null && !documents) listScrollY = reportScroll.scrollY
                    startActivity(android.content.Intent(this, com.example.georeport.ui.profile.ProfileActivity::class.java).apply {
                        if (admin) putExtra("adminDestination", adminSection)
                    })
                }
                !admin -> SessionNavigation.route(this)
                else -> openAdminSection(tab)
            }
        })
        updateWindowChrome()
        status = text(content, "").apply { setInlineFeedback("Cargando…") }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; content.addView(this) }
    }

    /** Abre una sección administrativa y reinicia la selección del listado al cambiar de destino. */
    private fun openAdminSection(section: Int) {
        adminSection = section
        selectedId = null
        quickFilter = 0
        stateFilter = "Todos"
        listScrollY = 0
        visibleCount = 20
        refresh()
    }
    /** Ajusta la visibilidad de la marca y la navegación al tamaño útil y al teclado. */
    private fun updateWindowChrome() {
        val window = usableWindow ?: return
        if (toolbarHost.childCount > 0) {
            toolbarHost.getChildAt(0).visibility = if (window.heightDp < 440) View.GONE else View.VISIBLE
        }
        navigationHost.visibility = if (window.keyboardVisible) View.GONE else View.VISIBLE
    }

    /** Sincroniza la bandeja o recarga el detalle y muestra errores sin perder los datos locales disponibles. */
    private fun refresh(reloadDecision: Boolean = false) {
        if(busy || !SessionNavigation.require(this, requiredRole)) return
        job?.cancel(); searchJob?.cancel()
        photoJobs.forEach { it.cancel() }; photoJobs.clear()
        scaffold()
        if (documents) renderDocuments()
        job = lifecycleScope.launch {
            try {
                val id = selectedId
                val syncError = when {
                    documents -> withContext(Dispatchers.IO) { synchronizeReports() }
                    id == null -> {
                        val (rows, attempts, failure) = withContext(Dispatchers.IO) {
                            val failure = synchronizeReports()
                            val reports = service.list()
                            val attempts = if (deliveries) reports.filter { deliveryState(it.state) }
                                .associate { it.report.id to service.attempts(it.report.id) } else emptyMap()
                            Triple(reports, attempts, failure)
                        }
                        deliveryAttempts = attempts
                        renderList(if (deliveries) rows.filter { deliveryState(it.state) } else rows, failure == null)
                        failure
                    }
                    else -> {
                        val (result, failure) = withContext(Dispatchers.IO) {
                            val failure = if (reloadDecision) {
                                try {
                                    service.refreshDecision(id)
                                    null
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    e.takeUnless { it is ServerException && it.status == 404 }
                                }
                            } else null
                            Triple(service.detail(id), service.events(id), if (admin) service.attempts(id) else emptyList()) to failure
                        }
                        renderDetail(result.first, result.second, result.third)
                        failure
                    }
                }
                val syncMessage = syncError?.let {
                    val nextStep = it.sessionFeedback() ?: if (admin) {
                        "Pulsa Actualizar cuando tengas conexión."
                    } else "Pulsa Actualizar / Reintentar cuando tengas conexión."
                    "Sincronización pendiente. $nextStep"
                }
                status.setInlineFeedback(syncMessage.orEmpty(), FeedbackTone.WARNING)
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                status.setInlineFeedback(
                    e.sessionFeedback() ?: if (admin) "No se pudo cargar la información. Pulsa Actualizar."
                        else "No se pudo cargar la información. Pulsa Actualizar / Reintentar.",
                    FeedbackTone.ERROR
                )
            }
        }
    }

    /** Actualiza los datos del servidor y devuelve el error para que la pantalla pueda usar la copia local. */
    private fun synchronizeReports(): Exception? = try {
        service.synchronize()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e
    }

    /** Presenta las exportaciones administrativas disponibles en la sección Documentos. */
    private fun renderDocuments() {
        body.addView(designPanel {
            heading(this, "Registro de reportes")
            text(this, "Elige un estado y un período para guardar el registro en PDF.", 14f)
            button(this, "Emitir documento PDF", ::showReportPdfOptions)
        })
        body.addView(designPanel {
            heading(this, "Registro mensual")
            text(this, "Descarga en CSV los reportes atendidos durante los últimos 30 días.", 14f)
            button(this, "Descargar registro mensual", ::requestMonthlyReport).applyGeoSecondaryButton()
        })
    }

    /** Comprueba que la sesión administrativa puede iniciar una descarga. */
    private fun canExportReports(): Boolean {
        if (!admin || exportJob?.isActive == true || !SessionNavigation.require(this, Role.ADMINISTRADOR)) return false
        if (job?.isActive == true) {
            content.showFeedback("Espera a que termine la actualización de reportes.", FeedbackTone.INFO, navigationHost)
            return false
        }
        return true
    }

    /** Abre el selector de Android para que el administrador elija dónde guardar el CSV mensual. */
    private fun requestMonthlyReport() {
        if (!canExportReports()) return
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
        try {
            monthlyReportDocument.launch("georeport-atendidos-$stamp.csv")
        } catch (_: ActivityNotFoundException) {
            content.showFeedback("El dispositivo no tiene un selector de archivos disponible.", FeedbackTone.ERROR, navigationHost)
        }
    }

    /** Escribe el registro mensual en la ubicación seleccionada y muestra el resultado. */
    private fun saveMonthlyReport(destination: Uri) {
        exportJob = lifecycleScope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    val reports = service.monthlyHandledReports()
                    val output = checkNotNull(contentResolver.openOutputStream(destination, "wt"))
                    output.bufferedWriter(Charsets.UTF_8).use { writeMonthlyReportCsv(it, reports) }
                    reports.size
                }
                val message = when (count) {
                    0 -> "Archivo guardado. No hay reportes atendidos en los últimos 30 días."
                    1 -> "Registro guardado con 1 reporte atendido."
                    else -> "Registro guardado con $count reportes atendidos."
                }
                content.showFeedback(message, FeedbackTone.SUCCESS, navigationHost)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                content.showFeedback("No se pudo guardar el registro. Elige otra ubicación e inténtalo de nuevo.", FeedbackTone.ERROR, navigationHost)
            }
        }
    }

    /** Permite seleccionar el grupo de reportes y el período del documento administrativo. */
    private fun showReportPdfOptions() {
        if (!canExportReports()) return
        val filters = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val buttons = ReportRegisterFilter.entries.associateWith { filter ->
            MaterialRadioButton(this).apply {
                id = View.generateViewId()
                text = filter.label
                minimumHeight = dp(48)
                filters.addView(this)
            }
        }
        filters.check(buttons.getValue(ReportRegisterFilter.ALL).id)
        val period = MaterialCheckBox(this).apply {
            text = "Solo últimos 30 días"
            minimumHeight = dp(48)
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), dp(4))
            addView(filters)
            addView(period)
        }
        geoAlertDialog().setTitle("Emitir documento PDF")
            .setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Guardar PDF") { _, _ ->
                val selected = buttons.entries.firstOrNull { it.value.id == filters.checkedRadioButtonId }?.key
                    ?: ReportRegisterFilter.ALL
                requestReportPdf(ReportRegisterSelection(selected, period.isChecked))
            }.show()
    }

    /** Conserva la selección mientras Android solicita la ubicación del PDF. */
    private fun requestReportPdf(selection: ReportRegisterSelection) {
        if (!canExportReports()) return
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
        pendingPdfSelection = selection
        try {
            reportPdfDocument.launch("georeport-registro-$stamp.pdf")
        } catch (_: ActivityNotFoundException) {
            pendingPdfSelection = null
            content.showFeedback("El dispositivo no tiene un selector de archivos disponible.", FeedbackTone.ERROR, navigationHost)
        }
    }

    /** Genera el PDF fuera del hilo de interfaz y lo guarda en el destino elegido. */
    private fun saveReportPdf(destination: Uri, selection: ReportRegisterSelection) {
        exportJob = lifecycleScope.launch {
            try {
                val count = withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    val rows = service.reportRegister(selection, now)
                    checkNotNull(contentResolver.openOutputStream(destination, "wt")).buffered().use { output ->
                        writeReportRegisterPdf(output, selection, rows, now)
                    }
                    rows.size
                }
                val message = if (count == 0) "PDF guardado. No hay reportes para los filtros seleccionados."
                              else "Registro PDF guardado."
                content.showFeedback(message, FeedbackTone.SUCCESS, navigationHost)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                content.showFeedback("No se pudo guardar el PDF. Elige otra ubicación e inténtalo de nuevo.", FeedbackTone.ERROR, navigationHost)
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
            helperText = when {
                deliveries -> "Busca por código, entidad o comprobante"
                admin -> "Busca por código, ubicación o descripción"
                else -> "Busca por descripción, categoría o referencia"
            }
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
            hint = if (deliveries) "Buscar envíos" else "Buscar reportes"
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
            deliveries -> listOf("Todos", "Entregados", "Sin confirmar")
            admin -> listOf("Pendientes", "Aprobados", "Descartados", "Todos")
            else -> listOf("Todos", "En curso", "Cerrados")
        }
        val chips = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = !admin || stateFilter == "Todos"
        }
        labels.forEachIndexed { index, label ->
            chips.addView(Chip(this).apply {
                id = View.generateViewId()
                text = label
                isCheckable = true
                isChecked = quickFilter == index && (!admin || stateFilter == "Todos")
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
        if (admin && listScrollY > 0) {
            val scrollY = listScrollY
            results.doOnLayout {
                if (selectedId == null) reportScroll.scrollTo(0, scrollY)
            }
        }
    }

    /** Reorganiza el buscador y el botón de filtros según el ancho disponible. */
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

    /** Reúne el estado, categoría, edad y orden que están seleccionados. */
    private fun currentReportFilters() = ReportFilterSelection(
        state = ReportState.entries.firstOrNull { it.name == stateFilter },
        category = categoryFilter.takeUnless { it == "Todas" },
        ageDays = maxAgeDays,
        newest = newest
    )

    /** Aplica la selección de filtros y vuelve a la primera página de resultados. */
    private fun applyReportFilters(selection: ReportFilterSelection) {
        stateFilter = selection.state?.name ?: "Todos"
        categoryFilter = selection.category ?: "Todas"
        maxAgeDays = selection.ageDays
        newest = selection.newest
        reportTabs.isSelectionRequired = !admin || selection.state == null
        if (reportTabs.isSelectionRequired) reportTabs.check(reportTabs.getChildAt(quickFilter).id)
        else reportTabs.clearCheck()
        updateAppliedFilterChips(selection)
        searchJob?.cancel()
        visibleCount = 20
        renderResults()
    }

    /** Actualiza el contador de filtros y muestra los controles para quitar los activos. */
    private fun updateAppliedFilterChips(selection: ReportFilterSelection) {
        val active = selection.activeCount
        reportFilterButton.text = if (active == 0) "Filtros" else "Filtros ($active)"
        appliedFilterChips.removeAllViews()
        appliedFilterChips.visibility = if (active == 0) View.GONE else View.VISIBLE
        selection.state?.let { state ->
            addAppliedFilterChip("estado", if (admin) adminStateLabel(state) else state.reportFilterLabel()) {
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

    /** Añade un chip accesible para retirar un filtro individual. */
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

    /** Abre el panel con las opciones válidas para la bandeja actual. */
    private fun showReportFilters() {
        WindowCompat.getInsetsController(window, reportSearch).hide(WindowInsetsCompat.Type.ime())
        val categories = (IncidentTypes.names + cachedRows.map { it.report.category }).distinct()
        ReportFiltersSheet(
            this,
            currentReportFilters(),
            categories,
            stateDefaultLabel = if (admin) "Estado de la bandeja" else "Todos los estados",
            stateLabel = { if (admin) adminStateLabel(it) else it.reportFilterLabel() },
            availableStates = if (deliveries) ReportState.entries.filter(::deliveryState) else ReportState.entries
        ) { selection ->
            if (!admin && !matchesMyReportsTab(selection.state, quickFilter)) quickFilter = 0
            applyReportFilters(selection)
        }.show()
    }

    /** Adapta las etiquetas de estado a los términos del panel administrativo. */
    private fun adminStateLabel(state: ReportState) = when (state) {
        ReportState.RECHAZADO -> "Descartado"
        ReportState.CANALIZADO -> "Derivado"
        else -> state.displayLabel()
    }

    /** Guarda la posición de la lista administrativa y abre el detalle del reporte elegido. */
    private fun openReport(row: Tracking) {
        if (admin) listScrollY = reportScroll.scrollY
        selectedId = row.report.id
        refresh()
    }

    /** Identifica los estados que pertenecen a la bandeja de envíos. */
    private fun deliveryState(state: ReportState) =
        state in setOf(ReportState.APROBADO, ReportState.CANALIZADO, ReportState.RESUELTO)

    /** Identifica un reporte aprobado con intentos de envío sin recepción confirmada. */
    private fun deliveryFailed(row: Tracking) =
        row.state == ReportState.APROBADO && deliveryAttempts[row.report.id].orEmpty().isNotEmpty()

    /** Resume la situación del envío según el estado, el recibo y los intentos. */
    private fun deliveryLabel(row: Tracking, attempts: List<String>) = when {
        row.state == ReportState.RESUELTO -> "Resuelto"
        row.receipt != null || row.state == ReportState.CANALIZADO -> "Recibido por la entidad"
        attempts.isNotEmpty() -> "Recepción sin confirmar"
        else -> "Pendiente de envío"
    }

    /** Determina si un reporte corresponde a la pestaña ciudadana activa. */
    private fun matchesMyReportsTab(state: ReportState?, tab: Int): Boolean {
        if (state == null) return true
        val closed = state == ReportState.RECHAZADO || state == ReportState.RESUELTO
        return when (tab) {
            1 -> !closed
            2 -> closed
            else -> true
        }
    }

    /** Aplica las pestañas rápidas de envíos, administración o historial ciudadano. */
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
                3 -> true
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
            admin -> {
                val item = if (deliveries) "envíos" else "reportes"
                if (page.size < filtered.size) "Mostrando ${page.size} de ${filtered.size} $item"
                else "${filtered.size} de ${cachedRows.size} $item"
            }
            page.size < filtered.size -> "Mostrando ${page.size} de ${filtered.size} reportes encontrados"
            filtered.size == 1 -> "1 reporte encontrado"
            else -> "${filtered.size} reportes encontrados"
        }
        if (filtered.isEmpty()) {
            when {
                !admin && cachedRows.isEmpty() && !emptyMyReportsConfirmed ->
                    text(results, "No hay reportes disponibles", 20f)
                admin -> showAdminEmpty()
                cachedRows.isEmpty() -> {
                    text(results, "Aún no hay reportes", 20f)
                    text(results, "Los reportes enviados aparecerán aquí para consultar su seguimiento.")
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
            if (!admin) card.setOnClickListener { openReport(row) }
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
                deliveries -> deliveryLabel(row, deliveryAttempts[row.report.id].orEmpty())
                admin -> adminStateLabel(row.state)
                else -> row.state.displayLabel()
            }
            statusPill(metadata, row, label)
            val summaryText = when {
                !deliveries -> row.report.category
                row.institution != null -> row.institution
                deliveryFailed(row) -> "Entidad del primer intento"
                else -> "Pendiente de asignación"
            }
            text(metadata, summaryText, 14f).setPadding(0, dp(4), 0, 0)
            val detailText = when {
                !deliveries -> row.report.location
                row.receipt != null -> "Comprobante: ${row.receipt}"
                else -> date(row.report.createdAt)
            }
            text(metadata, detailText, 14f).setPadding(0, dp(2), 0, dp(2))
            if (admin && !deliveries) text(metadata, date(row.report.createdAt), 14f)
                .setTextColor(getColor(R.color.text_secondary))
            if (admin) {
                val action = if (deliveries) "Ver envío" else "Revisar"
                button(details, action) { openReport(row) }.apply {
                    applyGeoSecondaryButton()
                    contentDescription = "$action GR-${row.report.ticket}"
                }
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

    /** Explica por qué la bandeja administrativa está vacía y ofrece una salida acorde al filtro. */
    private fun showAdminEmpty() {
        val hasFilters = query.isNotBlank() || currentReportFilters().activeCount > 0
        val pending = !deliveries && quickFilter == 0 && !hasFilters
        results.addView(designPanel {
            heading(this, when {
                hasFilters -> "Sin coincidencias"
                cachedRows.isEmpty() && !emptyMyReportsConfirmed -> "No se pudo verificar la bandeja"
                pending -> "No hay reportes pendientes"
                deliveries -> "No hay envíos en esta vista"
                else -> "No hay reportes en esta vista"
            })
            if (hasFilters) {
                text(this, "Cambia la búsqueda o revisa los filtros aplicados.")
                button(this, "Editar filtros") { showReportFilters() }.applyGeoSecondaryButton()
            } else if (quickFilter != (if (deliveries) 0 else 3) && cachedRows.isNotEmpty()) {
                button(this, if (deliveries) "Ver todos los envíos" else "Ver todos los reportes") {
                    quickFilter = if (deliveries) 0 else 3
                    applyReportFilters(ReportFilterSelection(newest = newest))
                }.applyGeoSecondaryButton()
            }
        })
    }

    /** Muestra que no hay coincidencias en el historial y ofrece limpiar el criterio actual. */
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
    /** Muestra la etiqueta de estado con los colores correspondientes. */
    private fun statusPill(parent: LinearLayout, row: Tracking, label: String) {
        val colors = when {
            row.state == ReportState.RECHAZADO || label == "Recepción sin confirmar" ->
                R.color.status_red to R.color.accent_red
            label == "Pendiente de envío" -> R.color.mock_warning to R.color.status_on_warning
            label == "Recibido por la entidad" -> R.color.success_light to R.color.success_green
            row.state == ReportState.CANALIZADO -> R.color.status_blue to R.color.status_on_blue
            row.state == ReportState.APROBADO || row.state == ReportState.RESUELTO ->
                R.color.success_light to R.color.success_green
            else -> R.color.mock_warning to R.color.status_on_warning
        }
        text(parent, label, 14f).applyStatusPill(colors.first, colors.second)
    }

    /** Presenta seguimiento y acciones autorizadas. */
    private suspend fun renderDetail(row: Tracking, events: List<ReportEvent>, attempts: List<String>) {
        val report = row.report
        body.addView(designPanel {
            heading(this, "GR-${report.ticket}", 26f)
            val label = when {
                deliveries -> deliveryLabel(row, attempts)
                admin -> adminStateLabel(row.state)
                else -> row.state.displayLabel()
            }
            statusPill(this, row, label)
            addView(designText(report.category, 14f))
            addView(designText(date(report.createdAt), 14f))
            if (!deliveries) photo(report, 220, this)
        })
        /** Añade la evidencia, la descripción y la referencia geográfica al detalle. */
        fun addEvidence() {
            if (deliveries) body.addView(designPanel {
                heading(this, "Evidencia fotográfica", 17f)
                photo(report, 220, this)
            })
            body.addView(designPanel {
                heading(this, "Ubicación", 17f)
                addView(designText(report.location))
                val coordinates = if (report.latitude != null && report.longitude != null) {
                    "Coordenadas: ${report.latitude}, ${report.longitude}"
                } else "Coordenadas no disponibles"
                addView(designText(coordinates, 14f))
                val precision = if (report.locationConfirmed) "Ubicación confirmada por el ciudadano" else "Ubicación aproximada"
                addView(designText(precision, 14f))
            })
            body.addView(designPanel {
                heading(this, "Descripción", 17f)
                if (report.description.isNotBlank()) addView(designText(report.description))
                else if (admin) addView(designText("El reporte no incluye una descripción.", 14f))
                if (!admin) addView(designText("Referencia: ${report.id}", 14f))
            })
        }
        if (!deliveries) addEvidence()
        if (admin && !deliveries) renderAdminActions(row, attempts)
        if (!admin || deliveries || row.institution != null) body.addView(designPanel {
            heading(this, "Entidad", 17f)
            val name = row.institution ?: if (attempts.isNotEmpty()) {
                "Se usará la entidad del primer intento."
            } else "Pendiente de asignación"
            addView(designText(name, 14f))
        })
        if (row.receipt != null) body.addView(designPanel(R.color.success_light) {
            heading(this, "Recibido por la entidad", 17f)
            addView(designText("Comprobante: ${row.receipt}", 14f))
            row.receivedAt?.let { addView(designText("Recepción: $it", 14f)) }
            if (admin && row.state != ReportState.RESUELTO) {
                addView(designText("La recepción confirma la entrega. Registra la resolución cuando la incidencia se haya solucionado.", 14f))
            }
        })
        if (deliveries) {
            renderAdminActions(row, attempts)
            addEvidence()
        }
        if (admin) {
            val visibility = withContext(Dispatchers.IO) { service.visibility(report.id) }
            body.addView(designPanel {
                heading(this, "Datos del reporte", 17f)
                text(this, "Remitente: ${report.userEmail}", 14f)
                text(this, "Referencia: ${report.id}", 14f)
                heading(this, "Visibilidad en realidad aumentada", 17f)
                text(this, if (visibility.enabled) "Visible para otras cuentas de esta instalación" else "No compartido", 14f)
                if (row.state in listOf(ReportState.APROBADO, ReportState.CANALIZADO)) {
                    button(this, if (visibility.enabled) "Editar resumen público" else "Autorizar publicación en RA") {
                        share(report.id, visibility.description)
                    }.applyGeoSecondaryButton()
                }
                if (visibility.enabled) {
                    button(this, "Retirar autorización de RA") { perform({ service.setSharedVisibility(report.id, false) }) }
                        .applyGeoSecondaryButton()
                }
            })
        }
        heading(body, "Seguimiento")
        events.forEach { event ->
            body.addView(designPanel {
                val state = ReportState.entries.firstOrNull { it.name == event.to }?.let {
                    if (admin) adminStateLabel(it) else it.displayLabel()
                } ?: event.to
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
            heading(body, "Historial de envíos")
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
    /** Muestra las acciones disponibles para el administrador según el estado del reporte. */
    private fun renderAdminActions(row: Tracking, attempts: List<String>) {
        val report = row.report
        val code = "GR-${report.ticket}"
        when (row.state) {
            ReportState.ENVIADO -> button(body, "Iniciar revisión") { update(report.id, ReportState.EN_VALIDACION) }
            ReportState.EN_VALIDACION -> body.addView(designPanel {
                heading(this, "Decisión de revisión")
                button(this, "Comparar posibles duplicados") { compareReports(row) }.applyGeoSecondaryButton()
                button(this, "Aprobar reporte") {
                    geoAlertDialog(FeedbackTone.INFO)
                        .setTitle("¿Aprobar $code?")
                        .setMessage("El reporte quedará listo para derivarlo. GeoREport programará automáticamente un correo para el remitente.")
                        .setNegativeButton("Cancelar", null)
                        .setPositiveButton("Aprobar") { _, _ -> update(report.id, ReportState.APROBADO) }
                        .show()
                }
                button(this, "Descartar reporte") { reject(row) }.apply {
                    applyGeoSecondaryButton()
                    setTextColor(getColor(R.color.accent_red))
                }
            })
            ReportState.APROBADO -> {
                val retry = attempts.isNotEmpty()
                if (retry) text(body, "").setInlineFeedback(
                    "Recepción sin confirmar. Puedes reintentar con la entidad del primer envío.",
                    FeedbackTone.WARNING
                )
                button(body, if (retry) "Reintentar envío" else "Enviar a institución") { sendToInstitution(row) }
            }
            ReportState.CANALIZADO -> button(body, "Marcar como resuelto") {
                geoAlertDialog(FeedbackTone.INFO)
                    .setTitle("¿Marcar $code como resuelto?")
                    .setMessage("Confirma que la incidencia reportada ya se solucionó.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Marcar como resuelto") { _, _ -> update(report.id, ReportState.RESUELTO) }
                    .show()
            }
            else -> Unit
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
    /** Abre el formulario donde el administrador revisa o escribe el resumen público de realidad aumentada. */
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
    /** Crea el espacio visual de la evidencia con las dimensiones solicitadas. */
    private fun createPhotoView(report: IncidentReport, height: Int, parent: LinearLayout, width: Int?) =
        ImageView(this).apply {
            contentDescription = "Fotografía de ${report.category}"
            scaleType = if (width == null) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            background = roundedSurface(R.color.mock_panel, 8)
            clipToOutline = true
            parent.addView(this, LinearLayout.LayoutParams(width?.let { dp(it) } ?: -1, dp(height)))
        }

    /** Recupera y decodifica una evidencia autorizada fuera del hilo de interfaz. */
    private suspend fun loadPhoto(report: IncidentReport, maxEdge: Int) = withContext(Dispatchers.IO) {
        runCatching {
            val storage = PhotoStorage(this@ReportsActivity)
            service.photoFile(report)?.let { storage.preview(it, maxEdge) }
        }.getOrNull()
    }

    /** Carga miniaturas a medida que las tarjetas entran en el área visible. */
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

    /** Cancela las cargas de miniaturas y elimina las referencias de la lista anterior. */
    private fun clearListPhotos() {
        listPhotos.forEach { it.job?.cancel(); it.image.setImageDrawable(null) }
        listPhotos.clear()
    }

    /** Carga la foto del detalle y permite abrir una vista más grande cuando está disponible. */
    private fun photo(report: IncidentReport, height: Int, parent: LinearLayout = body, width: Int? = null) {
        val image = createPhotoView(report, height, parent, width)
        photoJobs.removeAll { it.isCompleted }
        photoJobs += lifecycleScope.launch {
            val bitmap = loadPhoto(report, 1280)
            if (bitmap == null) {
                image.visibility = View.GONE
                if (admin) text(parent, "Fotografía no disponible", 14f)
            } else {
                image.setImageBitmap(bitmap)
                if (admin) {
                    val code = "GR-${report.ticket}"
                    val action = button(parent, "Ampliar fotografía") {
                        val preview = ImageView(this@ReportsActivity).apply {
                            setImageBitmap(bitmap)
                            contentDescription = "Fotografía de $code"
                            adjustViewBounds = true
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            maxHeight = resources.displayMetrics.heightPixels * 3 / 5
                        }
                        geoAlertDialog().setTitle("Fotografía de $code")
                            .setView(preview).setPositiveButton("Cerrar", null).show()
                    }.apply {
                        applyGeoSecondaryButton()
                        contentDescription = "Ampliar fotografía de $code"
                    }
                    parent.removeView(action)
                    parent.addView(action, parent.indexOfChild(image) + 1)
                }
            }
        }
    }

    /** Ejecuta una acción en segundo plano y muestra su progreso, resultado o error. */
    private fun perform(
        action: () -> Unit,
        credentials: Boolean = false,
        feedback: TextView = status,
        onError: () -> Unit = {},
        done: () -> Unit = { refresh(); content.showFeedback("Cambios guardados", FeedbackTone.SUCCESS, navigationHost) }
    ) {
        if(busy) return
        busy = true
        feedback.setInlineFeedback("Procesando…")
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                busy = false
                feedback.setInlineFeedback("")
                done()
            }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                busy = false
                feedback.setInlineFeedback(reportActionFeedback(e, credentials), FeedbackTone.ERROR)
                onError()
            }
            finally { busy = false }
        }
    }

    /** Convierte los fallos de sesión, validación y envío en indicaciones para el usuario. */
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
                "Ya hay una decisión para este reporte. Pulsa Actualizar para consultarla."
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
                    "No se pudo completar el envío. Revisa la conexión y los datos del reporte."
                else -> error.connectionFeedback("No se pudo completar la acción. Inténtalo de nuevo.")
            }
        }
    }
    /** Solicita cambiar el estado del reporte desde una acción del panel. */
    private fun update(id: String, next: ReportState, note: String = "") = perform({ service.transition(id, next, note) })
    /** Envuelve una entrada de diálogo con el estilo compartido y soporte para errores. */
    private fun dialogField(input: TextInputEditText): TextInputLayout =
        TextInputLayout(this, null, com.google.android.material.R.attr.textInputStyle).apply {
            hint = input.hint
            input.hint = null
            setPadding(dp(24), dp(8), dp(24), dp(8))
            addView(input, LinearLayout.LayoutParams(-1, -2))
            input.doAfterTextChanged { if (error != null) error = null }
        }
    /** Busca posibles duplicados del mismo tipo y ordena candidatos por distancia y cercanía de fechas. */
    private fun compareReports(current: Tracking) {
        var candidates = emptyList<Tracking>()
        perform({
            candidates = service.list().filter {
                it.report.id != current.report.id && it.report.category == current.report.category &&
                    it.state != ReportState.RECHAZADO
            }.sortedWith(compareBy(
                { distanceBetween(current.report, it.report) ?: Float.MAX_VALUE },
                { kotlin.math.abs(current.report.createdAt - it.report.createdAt) }
            ))
        }) {
            if (candidates.isEmpty()) {
                content.showFeedback("No hay otros reportes de esta categoría para comparar", FeedbackTone.INFO, navigationHost)
                return@perform
            }
            val labels = candidates.map { candidate ->
                val report = candidate.report
                val distance = distanceBetween(current.report, report)
                val minutes = kotlin.math.abs(current.report.createdAt - report.createdAt) / 60_000
                val timeDifference = when {
                    minutes < 1 -> "Menos de 1 min de diferencia"
                    minutes < 60 -> "$minutes min de diferencia"
                    minutes < 1_440 -> "${minutes / 60} h de diferencia"
                    else -> "${minutes / 1_440} d de diferencia"
                }
                listOf("GR-${report.ticket} · ${report.location}", distanceLabel(distance), timeDifference).joinToString("\n")
            }.toTypedArray()
            MaterialAlertDialogBuilder(this).setTitle("Seleccionar reporte para comparar")
                .setItems(labels) { _, index -> showComparison(current, candidates[index]) }
                .setNegativeButton("Cancelar", null).show()
        }
    }

    /** Presenta los dos reportes para comparar lugar, fecha y evidencia antes de decidir. */
    private fun showComparison(current: Tracking, candidate: Tracking) {
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        ViewCompat.setAccessibilityPaneTitle(form, "Comparar reportes")
        heading(form, "Posible duplicado", 26f)
        val distance = distanceBetween(current.report, candidate.report)
        text(form, "").setInlineFeedback(
            "${distanceLabel(distance)}. Compara la ubicación, la fecha y la evidencia antes de decidir.",
            FeedbackTone.INFO
        )
        val sideBySide = (usableWindow?.widthDp ?: 0) >= 600 && resources.configuration.fontScale < 1.3f
        val comparison = LinearLayout(this).apply {
            orientation = if (sideBySide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        form.addView(comparison, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        listOf("Reporte en revisión" to current, "Reporte existente" to candidate).forEachIndexed { index, (label, row) ->
            val panel = designPanel {
                heading(this, label, 17f)
                addView(designText("GR-${row.report.ticket}", 20f))
                addView(designText(row.report.location, 14f))
                addView(designText(date(row.report.createdAt), 14f))
                photo(row.report, 112, this)
            }
            if (sideBySide) {
                panel.layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (index == 0) marginEnd = dp(12)
                }
            }
            comparison.addView(panel)
        }
        button(form, "Volver a la revisión") { dialog.dismiss() }
        button(form, "Revisar descarte") {
            dialog.dismiss()
            reject(current, "GR-${candidate.report.ticket}")
        }.applyGeoSecondaryButton()
        dialog.setContentView(ScrollView(this).apply { addView(form) })
        dialog.show()
    }

    /** Calcula la distancia entre reportes si ambos tienen coordenadas válidas. */
    private fun distanceBetween(first: IncidentReport, second: IncidentReport): Float? {
        val firstLat = first.latitude ?: return null
        val firstLon = first.longitude ?: return null
        val secondLat = second.latitude ?: return null
        val secondLon = second.longitude ?: return null
        if (!GeoProjection.validCoordinates(firstLat, firstLon) ||
            !GeoProjection.validCoordinates(secondLat, secondLon)) return null
        val distance = FloatArray(1)
        android.location.Location.distanceBetween(firstLat, firstLon, secondLat, secondLon, distance)
        return distance[0]
    }

    /** Expresa la distancia aproximada en metros o indica que no está disponible. */
    private fun distanceLabel(distance: Float?) =
        if (distance == null) "Distancia no disponible" else "Distancia aproximada: %.0f m".format(distance)

    /** Solicita el motivo de descarte y agrega la referencia comparada si corresponde. */
    private fun reject(row: Tracking, duplicateCode: String? = null) {
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        ViewCompat.setAccessibilityPaneTitle(form, "Descartar reporte")
        heading(form, "Descartar reporte", 26f)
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
        duplicateCode?.let { text(form, "Reporte comparado: $it", 14f) }
        val feedback = text(form, "").apply { setInlineFeedback("") }
        lateinit var confirm: MaterialButton
        lateinit var cancel: MaterialButton
        /** Bloquea temporalmente los campos y acciones del diálogo mientras se guarda el descarte. */
        fun setSaving(saving: Boolean) {
            input.isEnabled = !saving
            confirm.isEnabled = !saving
            cancel.isEnabled = !saving
            dialog.setCancelable(!saving)
            dialog.setCanceledOnTouchOutside(!saving)
        }
        confirm = button(form, "Confirmar descarte") {
            val reason = input.text?.toString()?.trim().orEmpty()
            if (reason.isBlank()) {
                field.error = "Indica el motivo"
                input.requestFocus()
            } else {
                val note = if (duplicateCode == null) reason else "$reason. Reporte comparado: $duplicateCode"
                setSaving(true)
                perform(
                    { service.transition(row.report.id, ReportState.RECHAZADO, note) },
                    feedback = feedback,
                    onError = { setSaving(false) }
                ) {
                    dialog.dismiss()
                    refresh()
                    content.showFeedback("Reporte descartado", FeedbackTone.SUCCESS, navigationHost)
                }
            }
        }.apply { applyGeoDestructiveButton() }
        cancel = button(form, "Cancelar") { dialog.dismiss() }.apply { applyGeoSecondaryButton() }
        dialog.setContentView(ScrollView(this).apply { addView(form) })
        dialog.show()
    }

    /** Carga el portal de Gestión de Riesgos para envíos nuevos o recupera el destino del primer intento para reintentar. */
    private fun sendToInstitution(row: Tracking) {
        var client: InstitutionClient? = null
        var institutions = emptyList<Institution>()
        var originalId: String? = null
        perform({
            originalId = service.attempts(row.report.id).firstOrNull()
                ?.split(" · ", limit = 3)?.getOrNull(1)
            val authenticated = service.institutionClient(this)
            client = authenticated
            institutions = service.institutions(authenticated).filter {
                it.id == (originalId ?: "riesgos-demo")
            }
        }) {
            val retry = originalId != null
            /** Verifica la categoría y pide autorización para compartir la evidencia con el destino elegido. */
            fun confirm(institution: Institution) {
                if (row.report.category !in institution.categories) {
                    content.showFeedback("Gestión de Riesgos no atiende esta categoría.", FeedbackTone.WARNING, navigationHost)
                    return
                }
                val action = if (retry) "Reintentar envío" else "Enviar"
                geoAlertDialog(FeedbackTone.INFO)
                    .setTitle("$action a ${institution.name}")
                    .setMessage("Se compartirá la descripción, las coordenadas y una copia de la fotografía del reporte GR-${row.report.ticket}. No se enviarán nombre ni contacto.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton(action) { _, _ ->
                        perform({ service.send(row.report.id, institution, checkNotNull(client)) }, onError = {
                            val message = status.text
                            refresh()
                            content.showFeedback(message, FeedbackTone.ERROR, navigationHost)
                        }) {
                            refresh()
                            content.showFeedback("Recepción confirmada por ${institution.name}", FeedbackTone.SUCCESS, navigationHost)
                        }
                    }.show()
            }
            when {
                institutions.isEmpty() -> content.showFeedback(
                    if (retry) "La entidad del primer envío no está disponible."
                    else "El portal de Gestión de Riesgos no está disponible.",
                    FeedbackTone.WARNING, navigationHost
                )
                retry -> confirm(institutions.first())
                else -> MaterialAlertDialogBuilder(this).setTitle("Seleccionar institución")
                    .setItems(arrayOf("Gestión de Riesgos")) { _, _ -> confirm(institutions.first()) }
                    .setNegativeButton("Cancelar", null).show()
            }
        }
    }

    /** Formatea una fecha y hora usando la configuración regional del dispositivo. */
    private fun date(value: Long) = DateFormat.getDateTimeInstance().format(Date(value))
}
