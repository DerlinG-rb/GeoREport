package com.example.georeport.ui.ar

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.*
import android.hardware.camera2.*
import android.location.*
import android.os.*
import android.provider.Settings
import android.text.TextUtils
import android.view.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.georeport.R
import com.example.georeport.data.*
import com.example.georeport.domain.GeoProjection
import com.example.georeport.domain.IncidentTypes
import com.example.georeport.ui.common.*
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.*
import java.text.DateFormat
import java.util.Date
import kotlin.math.*

class NearbyActivity : AppCompatActivity(), SensorEventListener, LocationListener, android.hardware.display.DisplayManager.DisplayListener {
    private val service by lazy { ReportService(this) }
    private lateinit var sensors: SensorManager
    private lateinit var locations: LocationManager
    private lateinit var texture: TextureView
    private lateinit var overlay: Markers
    private lateinit var permissionMenuItem: MenuItem
    private lateinit var previewMessage: TextView
    private lateinit var status: TextView
    private lateinit var dataStatus: TextView
    private lateinit var list: LinearLayout
    private lateinit var selected: MaterialButton
    private var selectedId: String? = null
    private var active = false
    private var permissionRequested = false
    private var radius = 500
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var opening = false
    private var previewReady = false
    private var generation = 0
    private var position: Location? = null
    private var lastQueryPosition: Location? = null
    private var queriedAt = 0L
    private var updatedLabel: String? = null
    private var queryJob: Job? = null
    private var queryGeneration = 0
    private var ticker: Job? = null
    private var rows = emptyList<NearbyIncident>()
    private var manualRows = emptyList<NearbyIncident>()
    private var quaternion: FloatArray? = null
    private var reliable = false
    private var sensorAvailable = false
    private var orientationAt = 0L
    private var cameraMessage = "Cámara pendiente"
    private var locationMessage: String? = null
    private var focalX = 1.0
    private var focalY = 1.0
    private var approximateFov = true
    private var lastDisplayRotation = -1
    private var activeCameraId: String? = null
    private var sensorOrientation = 90
    private var previewWidth = 640
    private var previewHeight = 480
    private val matrix = FloatArray(9)
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if(active) startResources()
    }

    /** Construye la pantalla y restaura el estado de presentación. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        radius = savedInstanceState?.getInt("radius", 500)?.takeIf { it in listOf(100,500,1000) } ?: 500
        permissionRequested = savedInstanceState?.getBoolean("permissions", false) ?: false
        sensors = getSystemService(SENSOR_SERVICE) as SensorManager
        locations = getSystemService(LOCATION_SERVICE) as LocationManager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@NearbyActivity, R.color.bg_light))
        }
        val brand = brandRow()
        root.addView(brand)
        root.addView(MaterialToolbar(this).apply {
            title = "Incidencias cercanas"
            setNavigationIcon(R.drawable.ic_arrow_back)
            navigationContentDescription = "Volver"
            setNavigationOnClickListener { finish() }
            menu.add("Ayuda").setIcon(android.R.drawable.ic_menu_help).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            menu.add("Selección manual").setIcon(R.drawable.ic_category).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            permissionMenuItem = menu.add("Permisos")
            menu.add("Ubicación")
            setOnMenuItemClickListener {
                when (it.title.toString()) {
                    "Ayuda" -> geoAlertDialog(FeedbackTone.INFO).setTitle("Explorar")
                        .setMessage("Asociación geográfica de reportes autorizados de esta instalación, no reconocimiento visual. Rumbo y distancia aproximados; no se conoce la altura del incidente. Apunta al entorno y toca un marcador. Los marcadores agrupados permiten elegir. Con ubicación u orientación imprecisas usa la selección manual.")
                        .setPositiveButton("Entendido", null).show()
                    "Selección manual" -> manualSelection()
                    "Permisos" -> geoAlertDialog(FeedbackTone.INFO).setTitle("Permisos")
                        .setPositiveButton("Solicitar") { _, _ -> requestPermissions() }
                        .setNeutralButton("Ajustes") { _, _ -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
                        .setNegativeButton("Cerrar", null).show()
                    "Ubicación" -> startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }; true
            }
        }, LinearLayout.LayoutParams(-1, -2))
        val frame = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = dp(14).toFloat()
            }
            clipToOutline = true
        }
        texture = TextureView(this); overlay = Markers()
        frame.addView(texture, FrameLayout.LayoutParams(-1,-1)); frame.addView(overlay, FrameLayout.LayoutParams(-1,-1))
        previewMessage = TextView(this).apply {
            id = R.id.nearbyPreviewMessage
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            text = cameraMessage
        }
        frame.addView(previewMessage, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        val notices = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        status = TextView(this).apply { setInlineFeedback("Buscando ubicación…") }
        dataStatus = TextView(this).apply { visibility = View.GONE }
        notices.addView(status, LinearLayout.LayoutParams(-1, -2))
        notices.addView(dataStatus, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        root.addView(notices, LinearLayout.LayoutParams(-1, -2).apply { marginStart = dp(12); marginEnd = dp(12) })
        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val selector = ChipGroup(this).apply { isSingleSelection = true; isSelectionRequired = true; isSingleLine = true }
        listOf(100,500,1000).forEach { meters ->
            selector.addView(Chip(this).apply {
                id = View.generateViewId(); text = "$meters m"; isCheckable = true; isChecked = radius == meters
                setEnsureMinTouchTargetSize(true)
                setOnCheckedChangeListener { _, checked ->
                    if (checked && radius != meters) { radius = meters; clearResults(); refresh() }
                }
            })
        }
        controls.addView(HorizontalScrollView(this).apply { addView(selector) }, LinearLayout.LayoutParams(0,-2,1f))
        controls.addView(androidx.appcompat.widget.AppCompatImageButton(this).apply {
            contentDescription = "Actualizar"
            setImageResource(R.drawable.ic_refresh)
            imageTintList = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(this@NearbyActivity, R.color.primary_blue))
            val background = android.util.TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, background, true)
            setBackgroundResource(background.resourceId)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { startResources(); refresh() }
        }, LinearLayout.LayoutParams(dp(48),dp(48)))
        root.addView(controls)
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f).apply { marginStart = dp(12); marginEnd = dp(12) })
        selected = MaterialButton(this).apply {
            text = "Seleccionar incidencia"; maxLines = 3
            setIconResource(R.drawable.ic_location)
            setOnClickListener { selectedId?.let { summary(it) } ?: manualSelection() }
        }
        root.addView(selected, LinearLayout.LayoutParams(-1,-2).apply {
            marginStart = dp(16); marginEnd = dp(16); bottomMargin = dp(8)
        })
        list = LinearLayout(this) // Contenedor de compatibilidad; la lista se abre bajo demanda.
        setContentView(root)
        fitScreenContent(root) { window ->
            brand.visibility = if (window.heightDp < 440) View.GONE else View.VISIBLE
        }
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            /** Abre la cámara cuando existe una superficie visible. */
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) { if(active) openCamera() }
            /** Recalcula la transformación al cambiar el tamaño disponible. */
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) { transformPreview() }
            /** Cierra la cámara antes de liberar la superficie. */
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { closeCamera(); return true }
            /** Recibe cuadros sin iniciar consultas ni operaciones de disco. */
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }
    }
    /** Conserva el radio elegido y si ya se solicitaron permisos al recrear la pantalla. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState); outState.putInt("radius", radius); outState.putBoolean("permissions", permissionRequested)
    }
    /** Reanuda los recursos después de comprobar la sesión. */
    override fun onResume() {
        super.onResume()
        if(!SessionNavigation.require(this)) return
        active = true
        (getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager).registerDisplayListener(this, Handler(mainLooper))
        startResources()
        if(!permissionRequested) { permissionRequested = true; requestPermissions() }
        ticker = lifecycleScope.launch {
            while(isActive) {
                if(lastDisplayRotation != rotation()) { lastDisplayRotation = rotation(); transformPreview() }
                updateStatus()
                if(queryPosition() == null) {
                    overlay.invalidate()
                    lastQueryPosition = null
                    dataStatus.setInlineFeedback("Selección manual disponible")
                } else if(queryJob?.isActive != true && SystemClock.elapsedRealtime() - queriedAt >= 30_000L) refresh()
                delay(1000)
            }
        }
    }
    /** Libera cámara, sensores y consultas al ocultar la pantalla. */
    override fun onPause() {
        (getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager).unregisterDisplayListener(this)
        active = false; ticker?.cancel(); queryGeneration++; queryJob?.cancel()
        sensors.unregisterListener(this); locations.removeUpdates(this); closeCamera()
        position = null; lastQueryPosition = null; quaternion = null; orientationAt = 0L; reliable = false
        clearResults(); manualRows = emptyList()
        super.onPause()
    }
    /** Solicita cámara y ubicación sin impedir la selección manual. */
    private fun requestPermissions() {
        permissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    /** Consulta si el sistema concedió el permiso solicitado. */
    private fun granted(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    /** Activa sensores, ubicación y cámara según capacidades y permisos. */
    @SuppressLint("MissingPermission")
    private fun startResources() {
        if(!active) return
        sensors.unregisterListener(this); locations.removeUpdates(this)
        reliable = false; orientationAt = 0L; quaternion = null
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        sensorAvailable = sensor != null && sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        locationMessage = null
        if(granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { locations.isProviderEnabled(it) }
            if(providers.isEmpty()) { position = null; locationMessage = "Ubicación desactivada. Actívala en Ajustes de ubicación." }
            providers.forEach { provider ->
                runCatching {
                    locations.requestLocationUpdates(provider, 1500L, 2f, this)
                    locations.getLastKnownLocation(provider)?.let { onLocationChanged(it) }
                }.onFailure { locationMessage = "No se pudo obtener la ubicación. Pulsa Actualizar." }
            }
        } else { position = null; locationMessage = "Permiso de ubicación denegado. Concédelo para buscar incidencias reales cercanas." }
        if(granted(Manifest.permission.CAMERA)) { if(texture.isAvailable) openCamera() }
        else { closeCamera(); cameraMessage = "Sin permiso de cámara. La lista sigue disponible con ubicación válida." }
        updateStatus()
    }
    /** Actualiza la ubicación y renueva las incidencias al desplazarse. */
    override fun onLocationChanged(location: Location) {
        if(!active || !GeoProjection.validCoordinates(location.latitude, location.longitude)) return
        val previous = position
        if(previous == null || location.elapsedRealtimeNanos >= previous.elapsedRealtimeNanos) position = Location(location)
        locationMessage = null
        val here = queryPosition()
        if(here != null) {
            val anchor = lastQueryPosition
            if(anchor == null || here.distanceTo(anchor) >= 25f) refresh()
            else showList()
        } else { lastQueryPosition = null }
        updateStatus()
    }
    /** Conserva la selección manual cuando se desactiva un proveedor. */
    override fun onProviderDisabled(provider: String) {
        lastQueryPosition = null; startResources()
    }
    /** Reanuda las solicitudes al activarse un proveedor de ubicación. */
    override fun onProviderEnabled(provider: String) { startResources() }
    /** Mantiene compatibilidad con el callback antiguo de ubicación. */
    @Deprecated("Legacy callback") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    /** Obtiene una lectura reciente con precisión suficiente para dibujar marcadores. */
    private fun goodPosition(): Location? = position?.takeIf {
        it.hasAccuracy() && it.accuracy.isFinite() && it.accuracy in 0f..50f &&
            (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) in 0..60_000_000_000L
    }
    /** Presenta avisos breves y oculta marcadores cuando la precisión es insuficiente. */
    private fun updateStatus() {
        if (lastDisplayRotation != rotation()) {
            lastDisplayRotation = rotation()
            transformPreview()
        }
        val needsPermission = !granted(Manifest.permission.CAMERA) ||
            (!granted(Manifest.permission.ACCESS_FINE_LOCATION) && !granted(Manifest.permission.ACCESS_COARSE_LOCATION))
        permissionMenuItem.isVisible = needsPermission
        previewMessage.apply {
            visibility = if (previewReady) View.GONE else View.VISIBLE
            text = cameraMessage
        }
        val here = goodPosition()
        when {
            here == null -> status.setInlineFeedback(locationMessage ?: "Buscando una ubicación precisa…", FeedbackTone.WARNING)
            previewReady && (!sensorAvailable || !reliable || SystemClock.elapsedRealtimeNanos() - orientationAt !in 0..2_000_000_000L) ->
                status.setInlineFeedback("Orientación imprecisa. Usa la selección manual.", FeedbackTone.WARNING)
            previewReady && approximateFov -> status.setInlineFeedback("Campo de visión aproximado")
            else -> status.setInlineFeedback("")
        }
        overlay.invalidate()
    }
    /** Cancela consultas anteriores y limpia selecciones que ya no son válidas. */
    private fun clearResults() {
        queryGeneration++; queryJob?.cancel(); rows = emptyList(); updatedLabel = null
        if(::list.isInitialized) list.removeAllViews()
        selectedId = null
        if(::selected.isInitialized) selected.text = "Seleccionar incidencia"
        if(::overlay.isInitialized) overlay.invalidate()
    }
    /** Carga los datos fuera del hilo principal y descarta respuestas obsoletas. */
    private fun refresh() {
        if(!active) return
        val here = queryPosition() ?: run { dataStatus.setInlineFeedback("Selección manual disponible"); return }
        val previousSelection = selectedId
        clearResults()
        val version = ++queryGeneration
        val requestedRadius = radius
        lastQueryPosition = Location(here)
        dataStatus.setInlineFeedback("Actualizando…")
        queryJob = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { service.nearby(here.latitude, here.longitude, requestedRadius) }
                if(!active || version != queryGeneration || queryPosition() == null) return@launch
                rows = result; selectedId = previousSelection?.takeIf { id -> result.any { it.incident.id == id } }; queriedAt = SystemClock.elapsedRealtime()
                updatedLabel = DateFormat.getTimeInstance().format(Date())
                dataStatus.setInlineFeedback(
                    when (result.size) {
                        0 -> "Sin incidencias cercanas"
                        1 -> "1 incidencia cercana"
                        else -> "${result.size} incidencias cercanas"
                    }
                )
                showList(); overlay.invalidate()
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                if(version != queryGeneration) return@launch
                rows = emptyList(); updatedLabel = null; list.removeAllViews(); overlay.invalidate()
                queriedAt = SystemClock.elapsedRealtime()
                dataStatus.setInlineFeedback("No se pudieron cargar las incidencias. Pulsa Actualizar.", FeedbackTone.ERROR)
            }
        }
    }
    /** Recalcula distancias desde la última ubicación para la selección manual. */
    private fun visibleRows(): List<NearbyIncident> {
        val here = position ?: return rows
        return rows.map { NearbyIncident(it.incident, GeoProjection.relative(here.latitude,here.longitude,it.incident.latitude,it.incident.longitude)) }
            .filter { it.position.distance <= radius }.sortedBy { it.position.distance }
    }
    /** Formatea una distancia aproximada o indica que no está disponible. */
    private fun distance(meters: Double) = if(!meters.isFinite()) "Distancia no disponible" else if(meters >= 1000) String.format(java.util.Locale.getDefault(), "Aprox. %.1f km", meters/1000) else "Aprox. ${meters.roundToInt()} m"
    /** Traduce el estado público para mostrarlo en la ficha. */
    private fun state(value: String) = if(value == "APROBADO") "Aprobado" else "Canalizado"
    /** Acepta una ubicación reciente aproximada para la lista, nunca para los marcadores. */
    private fun queryPosition(): Location? = position?.takeIf {
        it.hasAccuracy() && it.accuracy in 0f..500f &&
            SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos in 0..60_000_000_000L
    }
    /** Actualiza la ficha sin seleccionar automáticamente reportes fuera del encuadre. */
    private fun showList() {
        selectedId?.let { id -> rows.firstOrNull { it.incident.id == id }?.let { selectIncident(id) } }
    }
    /** Permite elegir reportes incluso cuando falta orientación o la ubicación está desactualizada. */
    private fun manualSelection(candidates: List<NearbyIncident> = visibleRows()) {
        if(candidates.isEmpty()) {
            lifecycleScope.launch {
                try {
                    val available = withContext(Dispatchers.IO) { service.sharedIncidents() }
                    if(!active) return@launch
                    manualRows = available.map { NearbyIncident(it, GeoProjection.Position(Double.NaN, Double.NaN)) }
                    if (manualRows.isEmpty()) dataStatus.setInlineFeedback("Sin incidencias cercanas") else manualSelection(manualRows)
                } catch(e: CancellationException) { throw e }
                catch(e: Exception) {
                    dataStatus.setInlineFeedback("No se pudieron cargar las incidencias. Pulsa Actualizar.", FeedbackTone.ERROR)
                }
            }
            return
        }
        MaterialAlertDialogBuilder(this).setTitle("Seleccionar incidencia")
            .setItems(candidates.map { "${IncidentTypes.icon(it.incident.category)} ${it.incident.category} · ${distance(it.position.distance)}" }.toTypedArray()) { _, index ->
                selectIncident(candidates[index].incident.id)
            }.setNegativeButton("Cerrar", null).show()
    }
    /** Muestra tipo, distancia y estado de la selección; el toque abre su detalle público. */
    private fun selectIncident(id: String) {
        val row = (visibleRows() + manualRows).firstOrNull { it.incident.id == id } ?: return
        selectedId = id
        selected.setIconResource(incidentIcon(row.incident.category))
        selected.text = "${row.incident.category} · ${distance(row.position.distance)}\n${state(row.incident.state)} · Ver detalle" + if(goodPosition() == null) " · Ubicación imprecisa" else ""
    }
    /** Consulta el detalle público vigente de la incidencia seleccionada. */
    private fun summary(id: String) {
        lifecycleScope.launch {
            try {
                val incident = withContext(Dispatchers.IO) { service.nearbyDetail(id) }
                if(!active) return@launch
                val here = position
                val d = here?.let { GeoProjection.relative(it.latitude,it.longitude,incident.latitude,incident.longitude).distance }

                val dialog = MaterialAlertDialogBuilder(this@NearbyActivity).setTitle(incident.category)
                    .setMessage("${incident.description}\n\nFecha: ${DateFormat.getDateTimeInstance().format(Date(incident.createdAt))}\nEstado actual: ${state(incident.state)} · ${d?.let { distance(it) } ?: "Distancia no disponible"}\n\n" +
                        if(incident.locationConfirmed) "Punto confirmado en el mapa; dirección y distancia aproximadas." else "Ubicación aproximada: GPS del teléfono o registro histórico sin confirmación del punto del incidente.")
                    .setPositiveButton("Cerrar", null)
                dialog.show()
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                clearResults()
                dataStatus.setInlineFeedback("Incidencia no disponible. Pulsa Actualizar.", FeedbackTone.ERROR)
            }
        }
    }
    /** Suaviza cuaterniones y proyecta orientación sin acceder a disco ni red. */
    override fun onSensorChanged(event: SensorEvent) {
        if(!active) return
        if(lastDisplayRotation != rotation()) { lastDisplayRotation = rotation(); transformPreview() }
        reliable = event.accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
        val elapsed = if (orientationAt == 0L) 0.0 else (event.timestamp - orientationAt) / 1_000_000_000.0
        orientationAt = event.timestamp
        if(!reliable) { quaternion = null; overlay.invalidate(); return }
        val next = FloatArray(4)
        SensorManager.getQuaternionFromVector(next, event.values)
        val last = quaternion
        if(last == null || elapsed <= 0 || elapsed > .5) quaternion = next else {
            val sign = if(last.indices.sumOf { (last[it]*next[it]).toDouble() } < 0) -1 else 1
            // Same response time across devices with different sensor rates.
            val blend = (1.0 - exp(-elapsed / .08)).toFloat()
            for(i in last.indices) last[i] = last[i] * (1f - blend) + next[i] * sign * blend
            val norm = sqrt(last.sumOf { (it*it).toDouble() }).toFloat()
            if(norm <= 0 || !norm.isFinite()) { reliable = false; return }
            for(i in last.indices) last[i] /= norm
        }
        val q = quaternion!!
        SensorManager.getRotationMatrixFromVector(matrix, floatArrayOf(q[1],q[2],q[3],q[0]))
        overlay.postInvalidateOnAnimation() // Draw on the display cadence, without I/O.
    }
    /** Actualiza la fiabilidad comunicada por el sensor. */
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) { reliable = accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM }
    /** Abre la cámara trasera y obtiene óptica, orientación y tamaño del flujo. */
    @SuppressLint("MissingPermission")
    private fun openCamera() {
        if(!active || opening || camera != null || !granted(Manifest.permission.CAMERA)) return
        val manager = getSystemService(CAMERA_SERVICE) as CameraManager
        try {
            val id = manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
                ?: error("No hay cámara trasera")
            activeCameraId = id
            val characteristics = manager.getCameraCharacteristics(id)
            sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val size = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!.getOutputSizes(SurfaceTexture::class.java)
                .filter { it.width <= 1920 }.minByOrNull { abs(it.width * it.height - 1280 * 720) } ?: error("Vista previa no compatible")
            previewWidth = size.width; previewHeight = size.height
            val sensor = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val focal = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            approximateFov = sensor == null || focal == null || focal <= 0 || sensor.width <= 0 || sensor.height <= 0
            if(!approximateFov) {
                // Center crop from sensor aspect to preview stream aspect, then to viewport in onDraw.
                val aspect = previewWidth.toDouble()/previewHeight
                val cropWidth = min(sensor!!.width.toDouble(), sensor.height * aspect)
                val cropHeight = min(sensor.height.toDouble(), sensor.width / aspect)
                focalX = 2 * focal!! / cropWidth; focalY = 2 * focal / cropHeight
            } else {
                // Explicit approximation: 60° horizontal FOV in native buffer coordinates.
                focalX = 1 / tan(Math.toRadians(30.0)); focalY = focalX * previewWidth / previewHeight
            }
            texture.surfaceTexture!!.setDefaultBufferSize(size.width, size.height); transformPreview()
            opening = true; cameraMessage = "Abriendo cámara…"
            val requestGeneration = generation
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                /** Configura la captura solo si la apertura sigue perteneciendo a la pantalla activa. */
                override fun onOpened(device: CameraDevice) {
                    if(!active || requestGeneration != generation || !texture.isAvailable) { device.close(); return }
                    opening = false; camera = device
                    val surface = Surface(texture.surfaceTexture)
                    try {
                        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(surface)
                            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                            set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
                            if(Build.VERSION.SDK_INT >= 31 && characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_ROTATE_AND_CROP_MODES)?.contains(CaptureRequest.SCALER_ROTATE_AND_CROP_NONE) == true) {
                                set(CaptureRequest.SCALER_ROTATE_AND_CROP, CaptureRequest.SCALER_ROTATE_AND_CROP_NONE)
                            }
                        }
                        @Suppress("DEPRECATION")
                        device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                            /** Inicia cuadros de cámara y habilita la proyección de marcadores. */
                            override fun onConfigured(value: CameraCaptureSession) {
                                if(!active || camera != device || requestGeneration != generation) { value.close(); surface.release(); return }
                                session = value
                                try {
                                    value.setRepeatingRequest(request.build(), null, Handler(mainLooper))
                                    previewReady = true; updateStatus()
                                } catch(e: Exception) { closeCamera(); cameraMessage = "No se pudo iniciar la vista previa. Usa la lista o reintenta."; updateStatus() }
                            }
                            /** Libera recursos tras una configuración de cámara fallida. */
                            override fun onConfigureFailed(value: CameraCaptureSession) {
                                surface.release()
                                if(requestGeneration == generation) { closeCamera(); cameraMessage = "Configuración de cámara no compatible. Lista disponible."; updateStatus() }
                            }
                            /** Libera la superficie de captura cuando termina la sesión. */
                            override fun onClosed(value: CameraCaptureSession) { surface.release() }
                        }, Handler(mainLooper))
                    } catch(e: Exception) { surface.release(); closeCamera(); cameraMessage = "Error al preparar la cámara. Usa la lista o reintenta."; updateStatus() }
                }
                /** Cierra la cámara desconectada y conserva la selección manual. */
                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    if(requestGeneration == generation) { closeCamera(); cameraMessage = "Cámara desconectada. Lista disponible."; updateStatus() }
                }
                /** Gestiona el error de cámara sin bloquear las demás funciones. */
                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    if(requestGeneration == generation) { closeCamera(); cameraMessage = "Error de cámara. Usa la lista o reintenta."; updateStatus() }
                }
            }, Handler(mainLooper))
        } catch(e: Exception) { opening = false; cameraMessage = "Cámara no disponible. Lista disponible."; updateStatus() }
    }
    /** Consulta la rotación actual de la pantalla que contiene la vista. */
    @Suppress("DEPRECATION")
    private fun rotation() = windowManager.defaultDisplay.rotation
    /** Reacciona a giros de 180° aunque el dispositivo no disponga de sensor de orientación. */
    override fun onDisplayChanged(displayId: Int) { transformPreview() }
    /** La incorporación de otra pantalla no cambia la cámara activa. */
    override fun onDisplayAdded(displayId: Int) = Unit
    /** Recalcula el encuadre si se retira una pantalla externa. */
    override fun onDisplayRemoved(displayId: Int) { transformPreview() }
    /** Compensa el escalado de TextureView y la rotación de pantalla sin repetir la del sensor. */
    private fun transformPreview() {
        if(texture.width == 0 || texture.height == 0) return
        activeCameraId?.let { id ->
            runCatching { (getSystemService(CAMERA_SERVICE) as CameraManager).getCameraCharacteristics(id).get(CameraCharacteristics.SENSOR_ORIENTATION) }
                .getOrNull()?.let { sensorOrientation = it }
        }
        // TextureView ya aplica SENSOR_ORIENTATION: solo contrarrotar la pantalla.
        val sensorSwap = sensorOrientation % 180 != 0
        val naturalW = if(sensorSwap) previewHeight.toFloat() else previewWidth.toFloat()
        val naturalH = if(sensorSwap) previewWidth.toFloat() else previewHeight.toFloat()
        val displaySwap = rotation() % 2 != 0
        val rotatedW = if(displaySwap) naturalH else naturalW
        val rotatedH = if(displaySwap) naturalW else naturalH
        val scale = max(texture.width / rotatedW, texture.height / rotatedH)
        val cx = texture.width / 2f; val cy = texture.height / 2f
        val transform = Matrix()
        transform.setScale(naturalW / texture.width, naturalH / texture.height, cx, cy)
        transform.postRotate(-rotation() * 90f, cx, cy)
        transform.postScale(scale, scale, cx, cy)
        texture.setTransform(transform)
        overlay.invalidate()
    }

    /** Invalida aperturas pendientes y libera la sesión de cámara. */
    private fun closeCamera() {
        generation++; session?.close(); session = null; camera?.close(); camera = null; opening = false; previewReady = false
        if(::overlay.isInitialized) overlay.invalidate()
    }
    inner class Markers : View(this@NearbyActivity) {
        private val paint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val targets = mutableListOf<Pair<RectF, MutableList<NearbyIncident>>>()
        private val icons = (IncidentTypes.names + IncidentTypes.legacy).associateWith {
            ContextCompat.getDrawable(this@NearbyActivity, incidentIcon(it))?.mutate()?.apply { setTint(Color.WHITE) }
        }
        init { contentDescription = "Marcadores geográficos. También disponibles en Selección manual." }
        /** Proyecta reportes frente a la cámara, prioriza el centro y agrupa colisiones. */
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas); targets.clear()
            val here = goodPosition() ?: return
            if(!active || !previewReady || !reliable || !sensorAvailable || SystemClock.elapsedRealtimeNanos() - orientationAt !in 0..2_000_000_000L) return
            // No incident altitude exists: horizontal direction only, not an object/depth anchor.
            val declination = GeomagneticField(here.latitude.toFloat(),here.longitude.toFloat(),if(here.hasAltitude()) here.altitude.toFloat() else 0f,System.currentTimeMillis()).declination.toDouble()
            val density = resources.displayMetrics.density
            @Suppress("DEPRECATION")
            val scaledDensity = resources.displayMetrics.scaledDensity
            paint.textSize = 14 * scaledDensity
            val line = paint.fontMetrics.let { it.descent - it.ascent } + 4*density
            val boxHeight = max(56*density, 2*line + 16*density)
            val half = min(150*density, width/2f)
            val swapped = ((sensorOrientation - rotation()*90 + 360)%360) % 180 != 0
            val bufferW = if (swapped) previewHeight.toDouble() else previewWidth.toDouble()
            val bufferH = if (swapped) previewWidth.toDouble() else previewHeight.toDouble()
            val scale = max(width/bufferW, height/bufferH)
            val fx = (if(swapped) focalY else focalX) * bufferW * scale / width
            val fy = (if(swapped) focalX else focalY) * bufferH * scale / height
            val projected = visibleRows().mapNotNull { row ->
                if(row.position.distance < 1) return@mapNotNull null
                val screen = GeoProjection.project(row.position.bearing,declination,this@NearbyActivity.matrix,rotation()) ?: return@mapNotNull null
                Triple(row, screen, hypot(screen.first * fx, screen.second * fy))
            }.sortedWith(compareBy<Triple<NearbyIncident, Pair<Double,Double>, Double>> { it.third }.thenBy { it.first.position.distance })
            projected.forEach { (row, screen, _) ->
                if(row.position.distance < 1) return@forEach // Bearing is undefined at the same coordinate; list remains usable.
                val x = (width/2.0 * (1 + screen.first*fx)).toFloat()
                val y = (height/2.0 * (1 + screen.second*fy)).toFloat()
                if(!x.isFinite() || !y.isFinite() || x !in 0f..width.toFloat() || y !in 0f..height.toFloat()) return@forEach
                val cx = x.coerceIn(half,width-half)
                val box = RectF(cx-half,y-boxHeight/2,cx+half,y+boxHeight/2)
                box.offset(0f, max(0f, -box.top) - max(0f, box.bottom-height))
                val overlapping = targets.firstOrNull { RectF.intersects(it.first,box) }
                if(overlapping != null) { overlapping.second.add(row); return@forEach }
                if(boxHeight > height) return@forEach
                paint.color = ContextCompat.getColor(this@NearbyActivity, R.color.primary_dark)
                canvas.drawRoundRect(box,dp(12).toFloat(),dp(12).toFloat(),paint)
                val icon = icons[row.incident.category]
                icon?.setBounds((box.left+8*density).toInt(),(box.top+8*density).toInt(),(box.left+28*density).toInt(),(box.top+28*density).toInt())
                icon?.draw(canvas)
                paint.color = Color.WHITE
                val left = box.left + 34*density
                val available = (box.right - left - 40*density).coerceAtLeast(1f)
                val lines = listOf(row.incident.category, distance(row.position.distance))
                lines.forEachIndexed { index, value ->
                    canvas.drawText(TextUtils.ellipsize(value,paint,available,TextUtils.TruncateAt.END).toString(),left,box.top+8*density-paint.fontMetrics.ascent+index*line,paint)
                }
                targets.add(box to mutableListOf(row))
            }
            targets.filter { it.second.size > 1 }.forEach { (box, group) ->
                paint.color = Color.WHITE
                canvas.drawText("+${group.size-1}", box.right-dp(30), box.bottom-dp(8), paint)
            }
        }
        /** Resuelve el marcador tocado y permite elegir dentro de los grupos. */
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if(event.action == MotionEvent.ACTION_DOWN) return targets.any { it.first.contains(event.x,event.y) }
            if(event.action == MotionEvent.ACTION_UP) {
                targets.firstOrNull { it.first.contains(event.x,event.y) }?.let { if(it.second.size > 1) manualSelection(it.second) else selectIncident(it.second.first().incident.id); performClick(); return true }
            }
            return super.onTouchEvent(event)
        }
        /** Expone el clic del marcador al sistema de accesibilidad. */
        override fun performClick(): Boolean { super.performClick(); return true }
    }
}
