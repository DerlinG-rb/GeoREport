package com.example.georeport.ui.home

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import com.example.georeport.ui.common.designPanel
import com.example.georeport.ui.common.designText
import com.example.georeport.ui.common.roundedSurface
import com.example.georeport.ui.common.dp
import com.example.georeport.ui.common.reportNavigation
import com.google.android.material.button.MaterialButton
import android.widget.ArrayAdapter
import androidx.annotation.StringRes
import com.example.georeport.ui.common.FeedbackTone
import com.example.georeport.ui.common.geoAlertDialog
import com.example.georeport.ui.common.setInlineFeedback
import com.example.georeport.ui.common.showFeedback
import com.example.georeport.ui.common.showFeedbackDialog
import com.example.georeport.ui.common.applyGeoSecondaryButton
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.example.georeport.ui.common.fitScreenContent
import com.example.georeport.R
import com.example.georeport.data.IncidentReport
import com.example.georeport.data.PhotoStorage
import com.example.georeport.data.ReportService
import com.example.georeport.data.ReportSaveResult
import com.example.georeport.data.ReportStore
import com.example.georeport.data.UserStore
import com.example.georeport.databinding.ActivityHomeBinding
import com.example.georeport.domain.Role
import com.example.georeport.notifications.ApprovalInbox
import com.example.georeport.notifications.ApprovalNotificationJob
import com.example.georeport.ui.auth.LoginActivity
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourcePolicy
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.io.File
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.random.Random

class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding
    private lateinit var userStore: UserStore
    private lateinit var reportStore: ReportStore
    private val approvalInbox by lazy { ApprovalInbox(this) }

    // Evidencia fotográfica
    private var selectedImageUri: Uri? = null
    private var selectedPhotoPath: String? = null
    private var tempCameraUri: Uri? = null
    private var photoJob: Job? = null
    private val photoStorage by lazy { PhotoStorage(this) }
    private var tempCameraPath: String? = null
    private var savingReport = false
    private var currentUserEmail: String = ""

    // OpenStreetMap y GPS
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var myLocationOverlay: MyLocationNewOverlay? = null
    private var incidentMarker: Marker? = null
    private var selectedIncidentPoint: GeoPoint? = null
    private var lastUserGeoPoint: GeoPoint? = null
    private var geocodeJob: Job? = null

    // Launcher para selección de archivo de imagen (Galería o Explorador)
    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            displaySelectedPhoto(it)
        }
    }

    // Launcher para tomar fotografía con cámara
    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success: Boolean ->
        val cameraPath = tempCameraPath
        if (success && tempCameraUri != null) {
            displaySelectedPhoto(tempCameraUri!!, cameraPath)
        } else {
            deleteCameraFile(cameraPath)
        }
        tempCameraUri = null
        tempCameraPath = null
    }

    // Launcher para permisos de cámara
    private val requestCameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            launchCamera()
        } else {
            showHomeFeedback(R.string.msg_camera_permission_required, FeedbackTone.WARNING)
        }
    }

    // Solicita ubicación y, en el primer acceso, los avisos de aprobación.
    private val requestHomePermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (Manifest.permission.ACCESS_FINE_LOCATION in permissions || Manifest.permission.ACCESS_COARSE_LOCATION in permissions) {
            if (hasLocationPermission()) {
                enableUserLocationOverlay()
                fetchRealGpsLocation(centerMap = true)
            } else {
                showHomeFeedback(R.string.gps_permission_required, FeedbackTone.WARNING)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            permissions[Manifest.permission.POST_NOTIFICATIONS] == true
        ) {
            ApprovalNotificationJob.schedule(this)
            lifecycleScope.launch { refreshNotifications() }
        }
    }

    private val incidentCategories by lazy {
        com.example.georeport.domain.IncidentTypes.names
    }

    /** Prepara la pantalla ciudadana, restaura el formulario y configura el mapa y las acciones. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configuración de OpenStreetMap antes de inflar vistas
        Configuration.getInstance().load(
            applicationContext,
            getSharedPreferences("${packageName}_osm", Context.MODE_PRIVATE)
        )

        Configuration.getInstance().apply {
            // Map tiles are disposable and must not occupy shared external storage.
            userAgentValue = "GeoREport/1.0 ($packageName)"
            osmdroidBasePath = File(cacheDir, "osmdroid").apply { mkdirs() }
            osmdroidTileCache = File(cacheDir, "osmdroid/tiles").apply { mkdirs() }
            tileFileSystemCacheMaxBytes = 64L * 1024 * 1024
            tileFileSystemCacheTrimBytes = 48L * 1024 * 1024
        }

        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        fitScreenContent(binding.root) { window ->
            keyboardVisible = window.keyboardVisible
            binding.bottomBar.visibility = if (stage == Stage.HOME && !keyboardVisible) View.VISIBLE else View.GONE
            if (!keyboardVisible) {
                val mapHeight = minOf(window.widthDp * 3 / 5, window.heightDp / 2).coerceIn(120, 360)
                val params = binding.reportMapCard.layoutParams
                if (params.height != dp(mapHeight)) {
                    params.height = dp(mapHeight)
                    binding.reportMapCard.layoutParams = params
                }
            }
            val stack = window.widthDp < 380 || resources.configuration.fontScale >= 1.3f
            adaptPhotoActions(binding.captureActions, stack)
            adaptPhotoActions(binding.photoActions, stack)
        }

        userStore = UserStore(this)
        reportStore = ReportStore(this)

        // Restaurar estado en caso de recreación
        if (savedInstanceState != null) {
            tempCameraUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                savedInstanceState.getParcelable("TEMP_CAMERA_URI", Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                savedInstanceState.getParcelable("TEMP_CAMERA_URI")
            }

            tempCameraPath = savedInstanceState.getString("TEMP_CAMERA_PATH")
            val restored = photoStorage.resolve(savedInstanceState.getString("SELECTED_PHOTO_PATH"))
            if (restored != null) {
                selectedPhotoPath = restored.absolutePath
                selectedImageUri = Uri.fromFile(restored)
                photoJob = lifecycleScope.launch {
                    setStorageBusy(true)
                    try {
                        val bitmap = withContext(Dispatchers.IO) { photoStorage.preview(restored) }
                        binding.ivIncidentPhoto.setImageBitmap(bitmap)
                        binding.layoutNoPhoto.visibility = View.GONE
                        binding.layoutPhotoPreview.visibility = View.VISIBLE
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        clearPhoto(deleteFile = false)
                    } finally {
                        setStorageBusy(false)
                    }
                }
            }
        }

        setupUserHeader()
        setupCategoriesDropdown()
        setupLocationClient()
        setupOpenStreetMap()
        setupListeners()
        setupReportFlow(savedInstanceState)
        if (savedInstanceState?.containsKey("report_lat") == true) {
            updateIncidentLocation(
                GeoPoint(savedInstanceState.getDouble("report_lat"), savedInstanceState.getDouble("report_lon")),
                resolveAddress = false
            )
        }
        val protectedPhoto = selectedPhotoPath
        val protectedCamera = tempCameraPath
        lifecycleScope.launch(Dispatchers.IO) {
            val expiry = System.currentTimeMillis() - 24L * 60 * 60 * 1000
            runCatching {
                File(filesDir, "report_photos").listFiles()?.forEach { file ->
                    if (file.absolutePath != protectedPhoto && file.lastModified() < expiry) {
                        deleteUnusedPhoto(file.absolutePath)
                    }
                }
                File(cacheDir, "camera_photos").listFiles()?.forEach { file ->
                    if (file.absolutePath != protectedCamera && file.lastModified() < expiry) {
                        deleteCameraFile(file.absolutePath)
                    }
                }
            }
        }
    }

    /** Guarda la etapa, la evidencia y los datos del formulario para recrear la pantalla. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("report_stage", stage.name)
        selectedIncidentPoint?.let {
            outState.putDouble("report_lat", it.latitude)
            outState.putDouble("report_lon", it.longitude)
        }
        tempCameraPath?.let { outState.putString("TEMP_CAMERA_PATH", it) }
        tempCameraUri?.let { outState.putParcelable("TEMP_CAMERA_URI", it) }
        selectedImageUri?.let { outState.putParcelable("SELECTED_IMAGE_URI", it) }
        selectedPhotoPath?.let { outState.putString("SELECTED_PHOTO_PATH", it) }
    }

    private enum class Stage { HOME, CAPTURE, REVIEW, SEND }
    private var stage = Stage.HOME
    private var keyboardVisible = false

    /** Ajusta la distribución de los botones de evidencia al espacio disponible. */
    private fun adaptPhotoActions(row: LinearLayout, stack: Boolean) {
        val orientation = if (stack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        for (index in 0 until row.childCount) {
            val child = row.getChildAt(index)
            val params = child.layoutParams as LinearLayout.LayoutParams
            val width = if (stack) LinearLayout.LayoutParams.MATCH_PARENT else 0
            val weight = if (stack) 0f else 1f
            val gap = if (stack || index == row.childCount - 1) 0 else dp(6)
            if (params.width != width || params.weight != weight || params.marginEnd != gap) {
                params.width = width
                params.weight = weight
                params.marginEnd = gap
                child.layoutParams = params
            }
        }
        if (row.orientation != orientation) row.orientation = orientation
    }

    /** Configura la navegación y el recorrido entre inicio, captura, revisión y envío. */
    private fun setupReportFlow(state: Bundle?) {
        binding.bottomBar.addView(reportNavigation(false, 1) {
            if (it == 2) binding.btnHistory.performClick() else binding.btnProfile.performClick()
        })
        binding.btnStartReport.setOnClickListener { showStage(Stage.CAPTURE) }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            /** Retrocede una etapa del formulario y respeta un guardado en curso. */
            override fun handleOnBackPressed() {
                if (savingReport) return
                when (stage) {
                    Stage.SEND -> showStage(Stage.REVIEW)
                    Stage.REVIEW -> showStage(Stage.CAPTURE)
                    Stage.CAPTURE -> showStage(Stage.HOME)
                    Stage.HOME -> finish()
                }
            }
        })
        val restored = state?.getString("report_stage")?.let(Stage::valueOf) ?: Stage.HOME
        showStage(if (restored == Stage.SEND) Stage.REVIEW else restored)
    }

    /** Muestra los campos y el progreso que corresponden a la etapa actual. */
    private fun showStage(next: Stage) {
        stage = next
        val dashboard = next == Stage.HOME
        val review = next == Stage.REVIEW
        binding.dashboard.visibility = if (dashboard) View.VISIBLE else View.GONE
        binding.dashboardActions.visibility = binding.dashboard.visibility
        binding.mapSection.visibility = if (dashboard || review) View.VISIBLE else View.GONE
        updateMapLabel()
        if (dashboard) incidentMarker?.closeInfoWindow()
        binding.bottomBar.visibility = if (dashboard && !keyboardVisible) View.VISIBLE else View.GONE
        binding.reportProgress.visibility = if (dashboard) View.GONE else View.VISIBLE
        binding.cardPhotoEvidence.visibility = if (next == Stage.CAPTURE || review) View.VISIBLE else View.GONE
        binding.cardIncidentCategory.visibility = if (review) View.VISIBLE else View.GONE
        binding.cardDetails.visibility = binding.cardIncidentCategory.visibility
        binding.confirmation.visibility = if (next == Stage.SEND) View.VISIBLE else View.GONE
        binding.btnSubmitReport.visibility = if (dashboard) View.GONE else View.VISIBLE
        binding.btnSubmitReport.text = if (next == Stage.SEND) "Enviar reporte" else "Continuar"
        binding.stageTitle.text = when (next) {
            Stage.HOME -> ""
            Stage.CAPTURE -> "Capturar incidencia"
            Stage.REVIEW -> "Revisar reporte"
            Stage.SEND -> "Enviar reporte"
        }
        val dots = listOf(binding.dotCapture, binding.dotReview, binding.dotSend)
        listOf(binding.stepCapture, binding.stepReview, binding.stepSend).forEachIndexed { index, label ->
            val step = index + 1
            val current = step == next.ordinal
            val complete = step < next.ordinal
            val labelColor = if (step <= next.ordinal) R.color.primary_dark else R.color.text_secondary
            label.setTextColor(ContextCompat.getColor(this, labelColor))
            label.isSelected = current
            dots[index].apply {
                text = if (complete) "✓" else step.toString()
                setTextColor(ContextCompat.getColor(this@HomeActivity, if (current || complete) R.color.white else labelColor))
                background = roundedSurface(if (current || complete) R.color.primary_dark else R.color.mock_panel, 100)
            }
        }
        binding.toolbarHome.navigationIcon = if (dashboard) null else ContextCompat.getDrawable(this, R.drawable.ic_arrow_back)
        binding.toolbarHome.navigationContentDescription = getString(R.string.navigate_back)
        binding.toolbarHome.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }

        binding.homeScrollView.post { binding.homeScrollView.scrollTo(0, 0) }
    }

    /** Construye el resumen de la incidencia para revisarla antes de confirmar el envío. */
    private fun confirmReport() {
        binding.confirmation.removeAllViews()
        binding.confirmation.addView(designText("Confirma tu reporte", 26f))
        binding.confirmation.addView(designText("Revisa la información antes de enviarlo.", 14f))
        val preview = binding.ivIncidentPhoto.drawable
        binding.confirmation.addView(designPanel {
            addView(ImageView(this@HomeActivity).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(preview?.constantState?.newDrawable(resources))
                contentDescription = "Fotografía del reporte"
            }, LinearLayout.LayoutParams(-1, dp(188)))
            addView(designText(binding.actvIncidentCategory.text.toString(), 20f))
            val location = binding.etLocation.text.toString().ifBlank { getString(R.string.msg_location_pinned) }
            addView(designText(location))
            addView(designText(binding.tvCoordinates.text.toString(), 14f))
            if (!binding.etDescription.text.isNullOrBlank()) addView(designText(binding.etDescription.text.toString()))
        })
        showStage(Stage.SEND)
    }

    /** Muestra el nombre de la cuenta en la cabecera del inicio ciudadano. */
    private fun setupUserHeader() {
        val sessionEmail = userStore.getSessionEmail()
        val userEmail = intent.getStringExtra(EXTRA_USER_EMAIL)
            ?.takeIf { it.isNotBlank() }
            ?: sessionEmail
            ?: ""

        currentUserEmail = userEmail
        val name = userStore.getUserName(userEmail) ?: getString(R.string.profile_user)
        binding.tvProfileName.text = name
        binding.greeting.text = "Hola, ${name.substringBefore(' ')}"
        binding.btnProfile.contentDescription = getString(R.string.profile_open_named, name)

    }

    /** Muestra el catálogo completo con iconos sin cambiar los valores almacenados. */
    private fun setupCategoriesDropdown() {
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_dropdown_item_1line, incidentCategories) {
            /** Muestra el nombre completo y el icono del tipo sin alterar el valor almacenado. */
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                return (super.getView(position, convertView, parent) as android.widget.TextView).apply {
                    isSingleLine = false; maxLines = 3
                    setCompoundDrawablesRelativeWithIntrinsicBounds(com.example.georeport.ui.common.incidentIcon(getItem(position).orEmpty()), 0, 0, 0)
                    compoundDrawablePadding = (8 * resources.displayMetrics.density).toInt()
                }
            }
        }
        binding.actvIncidentCategory.setAdapter(adapter)

        binding.actvIncidentCategory.setOnItemClickListener { _, _, position, _ ->
            syncSelectedChip(adapter.getItem(position).orEmpty())
        }
    }

    /** Obtiene el proveedor de ubicación de Google Play Services. */
    private fun setupLocationClient() {
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
    }

    /** Configura el mapa, las teselas y el marcador que representa el lugar de la incidencia. */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupOpenStreetMap() {
        binding.mapView.apply {
            // Use the application's explicit identity, rather than osmdroid's normalized
            // generic com.example package identity. Keep OSM's download restrictions.
            setTileSource(XYTileSource(
                "GeoREport-OSM", 0, 19, 256, ".png",
                arrayOf("https://tile.openstreetmap.org/"),
                "© OpenStreetMap contributors",
                TileSourcePolicy(2, TileSourcePolicy.FLAG_NO_BULK or
                    TileSourcePolicy.FLAG_NO_PREVENTIVE or
                    TileSourcePolicy.FLAG_USER_AGENT_MEANINGFUL)
            ))
            setUseDataConnection(true)
            minZoomLevel = 3.0
            maxZoomLevel = 19.0
            setMultiTouchControls(true)
            controller.setZoom(16.5)

            // Centro inicial por defecto antes de recibir GPS
            val defaultPoint = GeoPoint(-0.180653, -78.467838)
            controller.setCenter(defaultPoint)

            // Evitar que el NestedScrollView intercepte los gestos al interactuar con el mapa
            setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        binding.homeScrollView.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        binding.homeScrollView.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }
        }

        // Receptor de eventos de toque para seleccionar ubicación del incidente en el mapa
        val mapEventsReceiver = object : MapEventsReceiver {
            /** Selecciona como lugar de la incidencia el punto que se toca en el mapa. */
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                updateIncidentLocation(p)
                return true
            }

            /** Selecciona como lugar de la incidencia el punto de una pulsación larga. */
            override fun longPressHelper(p: GeoPoint): Boolean {
                updateIncidentLocation(p)
                return true
            }
        }
        val mapEventsOverlay = MapEventsOverlay(mapEventsReceiver)
        binding.mapView.overlays.add(0, mapEventsOverlay)

        // Marcador visual para el punto de la incidencia con Bitmap seguro para osmdroid
        incidentMarker = Marker(binding.mapView).apply {
            title = getString(R.string.map_incident_marker_title)
            snippet = getString(R.string.map_incident_marker_snippet)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            icon = getMarkerBitmapDrawable(R.drawable.ic_incident_pin)
            isDraggable = true
            setVisible(false) // Se hace visible cuando se fije un punto
            setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                /** Deja el seguimiento visual del arrastre al mapa hasta que se fija el punto. */
                override fun onMarkerDrag(marker: Marker?) {}
                /** Permite iniciar el arrastre del marcador sin modificar todavía el formulario. */
                override fun onMarkerDragStart(marker: Marker?) {}
                /** Guarda el nuevo punto de la incidencia cuando termina el arrastre del marcador. */
                override fun onMarkerDragEnd(marker: Marker?) {
                    marker?.position?.let { updateIncidentLocation(it) }
                }
            })
        }
        binding.mapView.overlays.add(incidentMarker)

        // Inicializar GPS si los permisos ya están concedidos
        checkLocationPermissionAndInit()
    }

    /** Convierte el recurso gráfico del marcador en una imagen utilizable en el mapa. */
    private fun getMarkerBitmapDrawable(drawableId: Int): BitmapDrawable {
        val drawable = ContextCompat.getDrawable(this, drawableId)
        if (drawable is BitmapDrawable) {
            return drawable
        }
        val width = if (drawable != null && drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 48
        val height = if (drawable != null && drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 48
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable?.setBounds(0, 0, canvas.width, canvas.height)
        drawable?.draw(canvas)
        return BitmapDrawable(resources, bitmap)
    }

    /** Solicita los permisos iniciales e inicia el mapa si el acceso a la ubicación ya está concedido. */
    private fun checkLocationPermissionAndInit() {
        val permissions = mutableListOf<String>()
        if (hasLocationPermission()) {
            enableUserLocationOverlay()
            fetchRealGpsLocation(centerMap = true)
        } else {
            permissions += Manifest.permission.ACCESS_FINE_LOCATION
            permissions += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        val settings = getPreferences(Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            userStore.sessionIdentity()?.second == Role.CIUDADANO &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !settings.getBoolean("approvalPermissionRequested", false)
        ) {
            permissions += Manifest.permission.POST_NOTIFICATIONS
            settings.edit().putBoolean("approvalPermissionRequested", true).apply()
        }
        if (permissions.isNotEmpty()) requestHomePermissions.launch(permissions.toTypedArray())
    }

    /** Comprueba si Android concedió ubicación precisa o aproximada. */
    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    /** Crea o reactiva la capa que muestra la posición del teléfono en el mapa. */
    @SuppressLint("MissingPermission")
    private fun enableUserLocationOverlay() {
        if (!hasLocationPermission()) return
        try {
            if (myLocationOverlay == null) {
                val provider = GpsMyLocationProvider(applicationContext)
                myLocationOverlay = MyLocationNewOverlay(provider, binding.mapView).apply {
                    enableMyLocation()
                }
                binding.mapView.overlays.add(myLocationOverlay)
            } else {
                myLocationOverlay?.enableMyLocation()
            }
            binding.mapView.invalidate()
        } catch (e: Exception) {
            // Manejado
        }
    }

    /** Solicita una posición actual de alta precisión y la aplica al mapa según la acción del usuario. */
    @SuppressLint("MissingPermission")
    private fun fetchRealGpsLocation(centerMap: Boolean, updateIncidentPoint: Boolean = true) {
        if (!hasLocationPermission()) {
            requestHomePermissions.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
            return
        }

        binding.tvCoordinates.text = getString(R.string.gps_status_searching)

        val cancellationTokenSource = CancellationTokenSource()
        try {
            fusedLocationClient.getCurrentLocation(
                Priority.PRIORITY_HIGH_ACCURACY,
                cancellationTokenSource.token
            ).addOnSuccessListener { location: Location? ->
                if (location != null) {
                    val geoPoint = GeoPoint(location.latitude, location.longitude)
                    lastUserGeoPoint = geoPoint
                    updateMapLabel()
                    if (updateIncidentPoint || selectedIncidentPoint == null) {
                        updateIncidentLocation(geoPoint)
                    } else if (selectedIncidentPoint != null) {
                        binding.tvCoordinates.text = String.format(
                            Locale.US,
                            "Lat: %.5f, Lon: %.5f",
                            selectedIncidentPoint!!.latitude,
                            selectedIncidentPoint!!.longitude
                        )
                    }
                    if (centerMap) {
                        binding.mapView.controller.animateTo(geoPoint, 17.5, 1000L)
                    }
                } else {
                    fallbackToLastLocation(centerMap, updateIncidentPoint)
                }
            }.addOnFailureListener {
                fallbackToLastLocation(centerMap, updateIncidentPoint)
            }
        } catch (e: SecurityException) {
            fallbackToLastLocation(centerMap, updateIncidentPoint)
        }
    }

    /** Intenta usar la última posición disponible si falla la lectura actual. */
    @SuppressLint("MissingPermission")
    private fun fallbackToLastLocation(centerMap: Boolean, updateIncidentPoint: Boolean = true) {
        if (!hasLocationPermission()) return
        try {
            fusedLocationClient.lastLocation.addOnSuccessListener { loc: Location? ->
                if (loc != null) {
                    val geoPoint = GeoPoint(loc.latitude, loc.longitude)
                    lastUserGeoPoint = geoPoint
                    updateMapLabel()
                    if (updateIncidentPoint || selectedIncidentPoint == null) {
                        updateIncidentLocation(geoPoint)
                    }
                    if (centerMap) {
                        binding.mapView.controller.animateTo(geoPoint, 17.0, 800L)
                    }
                } else {
                    onLocationUnavailable()
                }
            }.addOnFailureListener {
                onLocationUnavailable()
            }
        } catch (e: SecurityException) {
            onLocationUnavailable()
        }
    }

    /** Actualiza la pantalla cuando el dispositivo no devuelve una posición. */
    private fun onLocationUnavailable() {
        checkGpsProviderEnabled()
        if (selectedIncidentPoint != null) {
            binding.tvCoordinates.text = String.format(
                Locale.US,
                "Lat: %.5f, Lon: %.5f",
                selectedIncidentPoint!!.latitude,
                selectedIncidentPoint!!.longitude
            )
        } else {
            binding.tvCoordinates.text = getString(R.string.coordinates_default)
        }
    }

    /** Avisa si el usuario debe habilitar el proveedor de GPS. */
    private fun checkGpsProviderEnabled() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val isGpsEnabled = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
        if (!isGpsEnabled) {
            showHomeFeedback(R.string.gps_disabled_prompt, FeedbackTone.WARNING)
        }
    }

    /** Actualiza la indicación del mapa según la etapa del reporte y la ubicación disponible. */
    private fun updateMapLabel() {
        binding.tvMapInstruction.text = when {
            stage != Stage.HOME -> getString(R.string.map_instruction)
            lastUserGeoPoint != null -> getString(R.string.map_gps_available)
            else -> getString(R.string.map_location)
        }
    }

    /** Actualiza el marcador y las coordenadas del reporte y puede buscar la dirección. */
    private fun updateIncidentLocation(point: GeoPoint, resolveAddress: Boolean = true) {
        selectedIncidentPoint = point
        incidentMarker?.position = point
        incidentMarker?.setVisible(true)
        try {
            if (stage == Stage.REVIEW) incidentMarker?.showInfoWindow()
        } catch (e: Exception) {
            // Ignorado
        }
        binding.mapView.invalidate()

        binding.tvCoordinates.text = String.format(
            Locale.US,
            "Lat: %.5f, Lon: %.5f",
            point.latitude,
            point.longitude
        )

        if (resolveAddress) resolveAddressFromCoordinates(point)
    }

    /** Reemplaza la consulta de dirección anterior y muestra el resultado del punto elegido. */
    private fun resolveAddressFromCoordinates(point: GeoPoint) {
        geocodeJob?.cancel()
        geocodeJob = lifecycleScope.launch(Dispatchers.IO) {
            val geocoder = Geocoder(this@HomeActivity, Locale.getDefault())
            val addresses = getAddressesFromPoint(geocoder, point.latitude, point.longitude)
            val resolvedAddress = formatAddress(addresses, point)

            withContext(Dispatchers.Main) {
                binding.etLocation.setText(resolvedAddress)
            }
        }
    }

    /** Consulta la dirección en Geocoder mediante la API que admite la versión de Android. */
    private suspend fun getAddressesFromPoint(
        geocoder: Geocoder,
        latitude: Double,
        longitude: Double
    ): List<Address>? {
        if (!Geocoder.isPresent()) return null

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { continuation ->
                try {
                    geocoder.getFromLocation(latitude, longitude, 1, object : Geocoder.GeocodeListener {
                        /** Entrega las direcciones obtenidas si la consulta sigue activa. */
                        override fun onGeocode(addresses: MutableList<Address>) {
                            if (continuation.isActive) {
                                continuation.resume(addresses)
                            }
                        }

                        /** Completa la consulta sin dirección cuando falla el proveedor de geocodificación. */
                        override fun onError(errorMessage: String?) {
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                    })
                } catch (e: Exception) {
                    if (continuation.isActive) {
                        continuation.resume(null)
                    }
                }
            }
        } else {
            try {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(latitude, longitude, 1)
            } catch (e: Exception) {
                null
            }
        }
    }

    /** Formatea una dirección legible y usa las coordenadas si no hay dirección disponible. */
    private fun formatAddress(addresses: List<Address>?, point: GeoPoint): String {
        if (addresses.isNullOrEmpty()) {
            return String.format(Locale.US, "Lat: %.5f, Lon: %.5f", point.latitude, point.longitude)
        }
        val addr = addresses[0]
        val thoroughfare = addr.thoroughfare
        val subThoroughfare = addr.subThoroughfare
        val locality = addr.locality ?: addr.subAdminArea ?: addr.adminArea
        return when {
            thoroughfare != null && subThoroughfare != null && locality != null ->
                "$thoroughfare $subThoroughfare, $locality"
            thoroughfare != null && locality != null ->
                "$thoroughfare, $locality"
            thoroughfare != null ->
                thoroughfare
            addr.getAddressLine(0) != null ->
                addr.getAddressLine(0)
            else ->
                String.format(Locale.US, "Ubicación (%.5f, %.5f)", point.latitude, point.longitude)
        }
    }

    /** Relaciona los controles de inicio y del formulario con sus acciones de navegación, mapa, foto y envío. */
    private fun setupListeners() {
        binding.btnNearby.setOnClickListener {
            startActivity(Intent(this, com.example.georeport.ui.ar.NearbyActivity::class.java))
        }
        binding.btnHistory.setOnClickListener {
            startActivity(Intent(this, com.example.georeport.ui.reports.ReportsActivity::class.java))
        }
        // Acciones de evidencia fotográfica
        binding.btnTakePhoto.setOnClickListener {
            checkCameraPermissionAndLaunch()
        }

        binding.btnUploadFile.setOnClickListener {
            openFilePicker()
        }

        binding.btnChangePhoto.setOnClickListener {
            showPhotoSourceDialog()
        }

        binding.btnRemovePhoto.setOnClickListener {
            clearPhoto()
        }

        // Chips rápidos de tipo de incidencia
        binding.chipPothole.setOnClickListener { selectCategory(getString(R.string.category_pothole)) }
        binding.chipLighting.setOnClickListener { selectCategory(getString(R.string.category_lighting)) }
        binding.chipGarbage.setOnClickListener { selectCategory(getString(R.string.category_garbage)) }
        binding.chipWater.setOnClickListener { selectCategory(getString(R.string.category_water_leak)) }
        binding.chipTree.setOnClickListener { selectCategory(getString(R.string.category_fallen_tree)) }
        binding.chipTraffic.setOnClickListener { selectCategory(getString(R.string.category_traffic_sign)) }
        binding.chipOther.setOnClickListener { selectCategory(getString(R.string.category_other)) }

        // Acciones de ubicación GPS en OpenStreetMap
        binding.btnDetectLocation.setOnClickListener {
            fetchRealGpsLocation(centerMap = true, updateIncidentPoint = true)
        }

        binding.fabMyLocation.setOnClickListener {
            fetchRealGpsLocation(centerMap = true, updateIncidentPoint = false)
        }

        // Envío del reporte ciudadano
        binding.btnSubmitReport.setOnClickListener {
            when (stage) {
                Stage.CAPTURE -> {
                    if (photoJob?.isActive == true) return@setOnClickListener
                    if (selectedPhotoPath == null) showHomeFeedback(R.string.msg_photo_required, FeedbackTone.WARNING)
                    else showStage(Stage.REVIEW)
                }
                Stage.REVIEW -> validateAndSubmitReport(confirm = true)
                Stage.SEND -> validateAndSubmitReport()
                Stage.HOME -> Unit
            }
        }

        binding.btnProfile.setOnClickListener {
            startActivity(Intent(this, com.example.georeport.ui.profile.ProfileActivity::class.java))
        }
        binding.btnNotifications.setOnClickListener { showNotifications() }
    }

    /** Abre el selector del sistema para elegir una imagen de evidencia. */
    private fun openFilePicker() {
        try {
            pickImageLauncher.launch("image/*")
        } catch (error: ActivityNotFoundException) {
            Log.e("HomeActivity", "No image picker available", error)
            showHomeFeedback(R.string.msg_picker_unavailable, FeedbackTone.ERROR)
        }
    }

    /** Solicita el permiso de cámara o inicia la captura si ya está concedido. */
    private fun checkCameraPermissionAndLaunch() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            launchCamera()
        } else {
            requestCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    /** Crea un archivo temporal y entrega su URI a la cámara del sistema. */
    private fun launchCamera() {
        try {
            val imagesFolder = File(cacheDir, "camera_photos")
            check(imagesFolder.isDirectory || imagesFolder.mkdirs()) { "Camera storage unavailable" }
            val imageFile = File.createTempFile("incident_", ".jpg", imagesFolder)
            tempCameraPath = imageFile.absolutePath
            val uri = FileProvider.getUriForFile(
                this,
                "${applicationContext.packageName}.fileprovider",
                imageFile
            )
            tempCameraUri = uri
            takePictureLauncher.launch(uri)
        } catch (e: Exception) {
            deleteCameraFile(tempCameraPath)
            tempCameraPath = null
            tempCameraUri = null
            showHomeFeedback(R.string.msg_camera_error, FeedbackTone.ERROR)
        }
    }

    /** Ofrece tomar una foto o elegir otra imagen para la evidencia. */
    private fun showPhotoSourceDialog() {
        val options = arrayOf(
            getString(R.string.btn_take_photo),
            getString(R.string.btn_upload_file)
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.photo_prompt_title))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> checkCameraPermissionAndLaunch()
                    1 -> openFilePicker()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Importa la evidencia a almacenamiento privado y muestra su vista previa. */
    private fun displaySelectedPhoto(uri: Uri, cameraPath: String? = null) {
        photoJob?.cancel()
        photoJob = lifecycleScope.launch {
            setStorageBusy(true)
            var imported: File? = null
            var adopted = false
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    val file = photoStorage.import(uri)
                    imported = file
                    photoStorage.preview(file)
                }
                val previous = selectedPhotoPath
                selectedPhotoPath = imported!!.absolutePath
                selectedImageUri = Uri.fromFile(imported)
                adopted = true
                binding.ivIncidentPhoto.setImageBitmap(bitmap)
                binding.layoutNoPhoto.visibility = View.GONE
                binding.layoutPhotoPreview.visibility = View.VISIBLE
                withContext(Dispatchers.IO) { deleteUnusedPhoto(previous) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("HomeActivity", "Cannot import photo", error)
                showHomeFeedback(R.string.msg_photo_load_error, FeedbackTone.ERROR)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    if (!adopted) imported?.delete()
                    deleteCameraFile(cameraPath)
                }
                setStorageBusy(false)
            }
        }
    }

    /** Elimina la foto privada indicada si ningún reporte guardado la referencia. */
    private fun deleteUnusedPhoto(path: String?) {
        val file = photoStorage.resolve(path) ?: return
        // A photo may already belong to a saved report, including after recreation.
        if (!reportStore.usesPhoto(file.absolutePath)) file.delete()
    }

    /** Elimina el archivo temporal de una captura si sigue disponible. */
    private fun deleteCameraFile(path: String?) {
        if (path == null) return
        val file = File(path).canonicalFile
        if (file.parentFile == File(cacheDir, "camera_photos").canonicalFile) file.delete()
    }

    /** Habilita o deshabilita los controles mientras se procesa la foto o se guarda el reporte. */
    private fun setStorageBusy(busy: Boolean) {
        val enabled = !busy && !savingReport
        binding.btnSubmitReport.isEnabled = enabled
        binding.btnTakePhoto.isEnabled = enabled
        binding.btnUploadFile.isEnabled = enabled
        binding.btnChangePhoto.isEnabled = enabled
        binding.btnRemovePhoto.isEnabled = enabled
        binding.btnProfile.isEnabled = enabled
    }

    /** Quita la evidencia del formulario, borra su vista previa y limpia el archivo cuando corresponde. */
    private fun clearPhoto(deleteFile: Boolean = true) {
        photoJob?.cancel()
        val previous = selectedPhotoPath
        if (deleteFile) lifecycleScope.launch(Dispatchers.IO) {
            runCatching { deleteUnusedPhoto(previous) }
        }
        selectedPhotoPath = null
        selectedImageUri = null
        binding.ivIncidentPhoto.setImageDrawable(null)
        binding.layoutPhotoPreview.visibility = View.GONE
        binding.layoutNoPhoto.visibility = View.VISIBLE
    }

    /** Selecciona la categoría y actualiza la opción rápida correspondiente. */
    private fun selectCategory(categoryName: String) {
        binding.actvIncidentCategory.setText(categoryName, false)
        syncSelectedChip(categoryName)
    }

    /** Marca el chip de la categoría elegida o limpia la selección rápida. */
    private fun syncSelectedChip(categoryName: String) {
        when (categoryName) {
            getString(R.string.category_pothole) -> binding.chipPothole.isChecked = true
            getString(R.string.category_lighting) -> binding.chipLighting.isChecked = true
            getString(R.string.category_garbage) -> binding.chipGarbage.isChecked = true
            getString(R.string.category_water_leak) -> binding.chipWater.isChecked = true
            getString(R.string.category_fallen_tree) -> binding.chipTree.isChecked = true
            getString(R.string.category_traffic_sign) -> binding.chipTraffic.isChecked = true
            getString(R.string.category_other) -> binding.chipOther.isChecked = true
            else -> binding.chipGroupCategories.clearCheck()
        }
    }

    /** Valida campos, categoría y evidencia antes de guardar el reporte. */
    private fun validateAndSubmitReport(confirm: Boolean = false) {
        if (savingReport || photoJob?.isActive == true) return
        // 1. Validación de fotografía
        if (selectedImageUri == null || selectedPhotoPath == null) {
            showHomeFeedback(R.string.msg_photo_required, FeedbackTone.WARNING)
            binding.homeScrollView.smoothScrollTo(0, binding.cardPhotoEvidence.top)
            return
        }

        // 2. Validación de categoría
        val selectedCategory = binding.actvIncidentCategory.text?.toString()?.trim().orEmpty()
        if (selectedCategory !in incidentCategories) {
            binding.tilIncidentCategory.error = getString(R.string.msg_category_required)
            binding.homeScrollView.smoothScrollTo(0, binding.cardIncidentCategory.top)
            return
        } else {
            binding.tilIncidentCategory.error = null
        }

        if (confirm) {
            confirmReport()
            return
        }
        val description = binding.etDescription.text?.toString()?.trim().orEmpty()
        val point = selectedIncidentPoint
        val address = binding.etLocation.text?.toString()?.trim().orEmpty()
            .ifEmpty { getString(R.string.msg_location_pinned) }
        val ticketNumber = Random.nextInt(10000, 100000)
        val now = Date()

        val report = IncidentReport(
            ticket = ticketNumber,
            userEmail = currentUserEmail,
            category = selectedCategory,
            description = description,
            location = address,
            latitude = point?.latitude,
            longitude = point?.longitude,
            photoPath = selectedPhotoPath,
            createdAt = now.time
        )

        savingReport = true
        setStorageBusy(true)
        lifecycleScope.launch {
            try {
                val result = withContext(NonCancellable + Dispatchers.IO) {
                    if (photoStorage.resolve(report.photoPath) == null) ReportSaveResult.FAILED
                    else ReportService(this@HomeActivity).createWithResult(report)
                }
                if (result == ReportSaveResult.FAILED) {
                    showHomeFeedback(R.string.msg_report_save_error, FeedbackTone.ERROR)
                    return@launch
                }
                // Detach saved evidence immediately so repeated taps cannot submit it twice.
                resetForm()
                showStage(Stage.HOME)
                showReportSaved(report.ticket, result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showHomeFeedback(R.string.msg_report_save_error, FeedbackTone.ERROR)
            } finally {
                savingReport = false
                setStorageBusy(false)
            }
        }
    }

    /** Muestra un aviso en el inicio ciudadano junto a su barra de navegación. */
    private fun showHomeFeedback(@StringRes message: Int, tone: FeedbackTone) =
        binding.root.showFeedback(message, tone, binding.bottomBar)

    /** Confirma el guardado con el código del reporte y el resultado de sincronización. */
    private fun showReportSaved(ticketNumber: Int, result: ReportSaveResult) {
        val synced = result == ReportSaveResult.SYNCED
        showFeedbackDialog(
            tone = if (synced) FeedbackTone.SUCCESS else FeedbackTone.WARNING,
            title = getText(if (synced) R.string.msg_report_success_title else R.string.msg_report_local_title),
            message = getText(if (synced) R.string.msg_report_success_desc else R.string.msg_report_local_desc),
            detail = getString(R.string.msg_report_reference, ticketNumber),
            secondary = getText(R.string.dialog_btn_new_report),
            onSecondary = {
                resetForm()
                showStage(Stage.CAPTURE)
            },
            cancelable = false
        )
    }

    /** Limpia los datos, la evidencia y el punto del reporte para iniciar otro. */
    private fun resetForm() {
        clearPhoto(deleteFile = false)
        binding.actvIncidentCategory.setText("", false)
        binding.chipGroupCategories.clearCheck()
        binding.tilIncidentCategory.error = null
        binding.etDescription.text?.clear()
        binding.etLocation.text?.clear()
        selectedIncidentPoint = null
        incidentMarker?.setVisible(false)
        binding.tvCoordinates.text = getString(R.string.coordinates_default)
        binding.mapView.invalidate()
        binding.homeScrollView.smoothScrollTo(0, 0)
    }

    /** Pide confirmación antes de cerrar la sesión ciudadana. */
    private fun showLogoutDialog() {
        geoAlertDialog(FeedbackTone.WARNING)
            .setTitle(getString(R.string.btn_logout))
            .setMessage(getString(R.string.msg_logout_confirm))
            .setPositiveButton(getString(R.string.dialog_btn_logout)) { _, _ ->
                userStore.clearSession()
                val intent = Intent(this, LoginActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                startActivity(intent)
                finish()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private var notificationJob: Job? = null
    /** Actualiza el contador de notificaciones sin leer. */
    private fun updateBadge() {
        val items = approvalInbox.cached(currentUserEmail)
        val count = (0 until items.length()).count { !items.getJSONObject(it).optBoolean("is_read") }
        binding.notificationBadge.text = count.toString()
        binding.notificationBadge.visibility = if (count > 0) View.VISIBLE else View.GONE
        binding.btnNotifications.contentDescription = "Notificaciones: $count sin leer"
    }

    /** Sincroniza las lecturas pendientes y descarga la bandeja actual de la cuenta. */
    private suspend fun refreshNotifications(): Boolean {
        updateBadge()
        val email = currentUserEmail
        val result = withContext(Dispatchers.IO) { approvalInbox.refresh(email) }
        updateBadge()
        return result
    }

    /** Abre la bandeja de avisos y permite marcarlos como leídos. */
    private fun showNotifications() {
        lifecycleScope.launch {
            val online = refreshNotifications()
            approvalInbox.dismissNotification()
            val items = approvalInbox.cached(currentUserEmail)
            val body = android.widget.LinearLayout(this@HomeActivity).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                val pad = (20 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
            }
            if (!online || items.length() == 0) body.addView(android.widget.TextView(this@HomeActivity).apply {
                if (online) setInlineFeedback("No tienes notificaciones.")
                else setInlineFeedback(
                    "No se pudieron actualizar las notificaciones. Revisa tu conexión y sesión.",
                    FeedbackTone.WARNING
                )
            })
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val button = com.google.android.material.button.MaterialButton(this@HomeActivity).apply {
                    applyGeoSecondaryButton()
                    gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                    text = (if (!item.optBoolean("is_read")) "● " else "") + item.getString("message") + "\n" + item.getString("decided_at").take(10)
                    setOnClickListener {
                        item.put("is_read", true)
                        val email = currentUserEmail
                        approvalInbox.markRead(email, item.getString("id"))
                        text = item.getString("message") + "\n" + item.getString("decided_at").take(10)
                        updateBadge()
                        lifecycleScope.launch(Dispatchers.IO) { approvalInbox.refresh(email) }
                    }
                }
                body.addView(button, android.widget.LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = (8 * resources.displayMetrics.density).toInt()
                })
            }
            geoAlertDialog(FeedbackTone.INFO).setTitle("Notificaciones")
                .apply { if (items.length() > 0) setMessage("Toca un mensaje para marcarlo como leído.") }
                .setView(android.widget.ScrollView(this@HomeActivity).apply { addView(body) })
                .apply {
                    if (!approvalInbox.canNotify()) setNeutralButton("Ajustes de avisos") { _, _ -> openNotificationSettings() }
                }
                .setPositiveButton("Cerrar", null).show()
        }
    }

    /** Abre la configuración de Android para activar los avisos si se denegaron antes. */
    private fun openNotificationSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        }
        startActivity(intent)
    }

    /** Conserva el enlace de la notificación cuando Android reutiliza Inicio. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    /** Comprueba la sesión y reactiva el mapa y la consulta periódica de avisos. */
    override fun onResume() {
        super.onResume()
        if (!com.example.georeport.ui.common.SessionNavigation.require(this, com.example.georeport.domain.Role.CIUDADANO)) return
        binding.mapView.onResume()
        setupUserHeader()
        if (approvalInbox.canNotify()) ApprovalNotificationJob.schedule(this) else ApprovalNotificationJob.cancel(this)
        if (intent.getBooleanExtra(ApprovalInbox.EXTRA_OPEN_INBOX, false)) {
            intent.removeExtra(ApprovalInbox.EXTRA_OPEN_INBOX)
            showNotifications()
        }
        notificationJob?.cancel()
        notificationJob = lifecycleScope.launch {
            while (true) {
                refreshNotifications()
                kotlinx.coroutines.delay(15000)
            }
        }
        if (hasLocationPermission()) {
            myLocationOverlay?.enableMyLocation()
        }
    }

    /** Detiene la consulta periódica de avisos y suspende las actualizaciones del mapa. */
    override fun onPause() {
        super.onPause()
        notificationJob?.cancel()
        binding.mapView.onPause()
        myLocationOverlay?.disableMyLocation()
    }

    companion object cod {
        const val EXTRA_USER_EMAIL = "USER_EMAIL"
    }
}
