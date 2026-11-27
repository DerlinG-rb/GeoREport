package com.example.georeport.data

import android.content.Context
import android.content.ContentValues
import com.example.georeport.domain.*
import org.json.JSONObject
import java.io.File

data class Tracking(val report: IncidentReport, val state: ReportState, val institution: String?, val receipt: String?, val receivedAt: String?)
enum class ReportSaveResult { FAILED, LOCAL_ONLY, SYNCED }

data class ReportEvent(val from: String, val to: String, val at: Long, val actor: String, val note: String)

/** Guarda los reportes en el servidor y mantiene una copia local para consultas y reintentos. */
class ReportService internal constructor(
    private val users: UserStore,
    private val store: ReportStore,
    private val photos: PhotoStorage? = null
) {
    constructor(context: Context) : this(UserStore(context), ReportStore(context), PhotoStorage(context))
    private fun identity() = checkNotNull(users.sessionIdentity()) { "Inicia sesión nuevamente" }
    fun list(): List<Tracking> {
        val (email, role) = identity()
        return store.getAll().filter { ReportPolicy.canRead(role, email, it.userEmail) }.map { tracking(it) }
    }
    fun detail(id: String): Tracking {
        val (email, role) = identity()
        val report = store.find(id)
        check(report != null && ReportPolicy.canRead(role, email, report.userEmail)) { "Reporte no disponible para esta sesión" }
        return tracking(report)
    }
    private fun tracking(report: IncidentReport): Tracking = store.database.readableDatabase.rawQuery(
        "SELECT state,institution,receipt,received_at FROM workflow WHERE report_key=?", arrayOf(report.id)
    ).use { c ->
        if (!c.moveToFirst()) Tracking(report, ReportState.ENVIADO, null, null, null)
        else Tracking(report, ReportState.valueOf(c.getString(0)), c.getString(1), c.getString(2), c.getString(3))
    }
    /** Conserva el mismo identificador si debe reintentar el envío. */
    fun create(report: IncidentReport): Boolean = createWithResult(report) != ReportSaveResult.FAILED

    fun createWithResult(report: IncidentReport): ReportSaveResult {
        val (email, role) = identity()
        check(role == Role.CIUDADANO && report.userEmail == email) { "No autorizado" }
        require(IncidentTypes.accepts(report.category)) { "Tipo de incidencia inválido" }
        if (!store.save(report)) return ReportSaveResult.FAILED
        return if (runCatching {
            val photo = photos?.resolve(report.photoPath)
            check(report.photoPath == null || photo != null) { "Fotografía no disponible" }
            ModerationClient.sync(report, photo, ModerationClient.sessionToken(email))
        }.isSuccess) {
            ReportSaveResult.SYNCED
        } else ReportSaveResult.LOCAL_ONLY
    }
    fun events(id: String): List<ReportEvent> {
        val report = detail(id).report
        return listOf(ReportEvent("—", "ENVIADO", report.createdAt, report.userEmail, "Reporte ciudadano recibido")) +
            store.database.readableDatabase.rawQuery("SELECT old_state,new_state,at,actor,note FROM events WHERE report_key=? ORDER BY id", arrayOf(id)).use { c ->
                buildList { while(c.moveToNext()) add(ReportEvent(c.getString(0), c.getString(1), c.getLong(2), c.getString(3), c.getString(4))) }
            }
    }
    /** Delega aprobaciones y rechazos al servidor y replica su decisión durable. */
    fun transition(id: String, next: ReportState, note: String = "") {
        require(next != ReportState.CANALIZADO) { "Utiliza el envío confirmado por la API" }
        if(next in listOf(ReportState.APROBADO, ReportState.RECHAZADO)) {
            val (email, role) = identity()
            check(role == Role.ADMINISTRADOR) { "No autorizado" }
            ModerationClient.sessionToken(email)
            val old = detail(id)
            if(old.state != next) ReportPolicy.transition(role, old.state, next, note)
            ModerationClient.importReport(old.report)
            applyDecision(id, ModerationClient.decide(id, next.name, note))
        } else change(id, next, note)
    }
    /** Conecta la identidad local con la cuenta provisionada y sincroniza los reportes de su autor. */
    fun connectServer(token: String) {
        val (email, role) = identity()
        ModerationClient.connect(token, email, role.name)
        synchronize()
    }
    private fun upload(report: IncidentReport, secret: String) =
        ModerationClient.sync(report, photos?.resolve(report.photoPath), secret)

    /** Recupera el historial y completa los reportes locales del ciudadano. */
    fun synchronize() = synchronized(syncLock) {
        val (email, role) = identity()
        val secret = ModerationClient.sessionToken(email)
        val history = ModerationClient.history(secret)
        check(identity() == (email to role)) { "La sesión cambió" }
        val remotePhotos = mutableMapOf<String, Boolean>()
        for (index in 0 until history.length()) {
            val row = history.getJSONObject(index)
            val report = IncidentReport(
                ticket = row.getInt("ticket"),
                userEmail = row.getString("user_email"),
                category = row.getString("category"),
                description = row.getString("description"),
                location = row.getString("location"),
                latitude = row.optDouble("latitude").takeIf { it.isFinite() },
                longitude = row.optDouble("longitude").takeIf { it.isFinite() },
                photoPath = null,
                createdAt = row.getLong("created_at"),
                id = row.getString("id"),
                locationConfirmed = row.getInt("location_confirmed") == 1,
                hasRemotePhoto = row.getInt("has_photo") == 1
            )
            check(ReportPolicy.canRead(role, email, report.userEmail)) { "Reporte no autorizado" }
            store.cacheRemote(report)
            remotePhotos[report.id] = report.hasRemotePhoto
            if (!row.isNull("decision_id")) applyDecision(report.id, row, row.getString("decision_id"))
        }
        if (role == Role.CIUDADANO) {
            var pending = 0
            store.getAll().filter { it.userEmail == email }.forEach { report ->
                val remotePhoto = remotePhotos[report.id]
                if (remotePhoto == null || (!remotePhoto && photos?.resolve(report.photoPath) != null)) {
                    try {
                        upload(report, secret)
                    } catch (e: ServerException) {
                        if (e.status !in listOf(400, 409, 413)) throw e
                        pending++
                    }
                }
            }
            check(pending == 0) { "$pending reporte(s) pendiente(s) de sincronización" }
        }
    }

    fun photoFile(report: IncidentReport): File? {
        val (email, role) = identity()
        check(ReportPolicy.canRead(role, email, report.userEmail)) { "Reporte no autorizado" }
        val storage = photos ?: return null
        storage.resolve(report.photoPath)?.let { return it }
        if (!report.hasRemotePhoto) return null
        return storage.restore(report.id) {
            ModerationClient.downloadPhoto(report.id, it, ModerationClient.sessionToken(email))
        }
    }
    /** Consulta el servidor y recupera decisiones confirmadas cuya respuesta se perdió. */
    fun notification(id: String): org.json.JSONObject {
        val (email, role) = identity()
        detail(id)
        ModerationClient.sessionToken(email)
        if (role == Role.ADMINISTRADOR) ModerationClient.importReport(detail(id).report)
        val result = ModerationClient.status(id)
        if(role == Role.ADMINISTRADOR && result.has("id")) applyDecision(id, result)
        return result
    }
    /** Reintenta únicamente el evento fallido autorizado por el servidor. */
    fun retryNotification(id: String): org.json.JSONObject {
        val (email, role) = identity()
        check(role == Role.ADMINISTRADOR) { "No autorizado" }
        ModerationClient.sessionToken(email)
        detail(id)
        return ModerationClient.retry(id)
    }
    /** Replica una decisión durable una sola vez, preservando su fecha, motivo y administrador originales. */
    private fun applyDecision(id: String, result: JSONObject, event: String = result.getString("id")) {
        val next = ReportState.valueOf(result.getString("state"))
        require(next in listOf(ReportState.APROBADO, ReportState.RECHAZADO))
        val db = store.database.writableDatabase
        db.beginTransaction()
        try {
            val exists = db.rawQuery("SELECT 1 FROM server_decisions WHERE event_id=?", arrayOf(event)).use { it.moveToFirst() }
            if(!exists) {
                val old = detail(id)
                // Los estados posteriores (canalizado/resuelto) no retroceden al reconciliar.
                if(old.state in listOf(ReportState.ENVIADO, ReportState.EN_VALIDACION)) {
                    db.execSQL("UPDATE workflow SET state=? WHERE report_key=?", arrayOf(next.name, id))
                    db.insertOrThrow("events", null, ContentValues().apply {
                        put("report_key", id); put("old_state", old.state.name); put("new_state", next.name)
                        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                        put("at", stamp.parse(result.getString("decided_at").take(19))!!.time)
                        put("actor", result.getString("admin_id")); put("note", result.getString("reason"))
                    })
                }
                db.insertOrThrow("server_decisions", null, ContentValues().apply { put("event_id", event); put("report_key", id) })
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    private fun change(id: String, next: ReportState, note: String, institution: String? = null, receipt: String? = null, receivedAt: String? = null) {
        val db = store.database.writableDatabase
        db.beginTransaction()
        try {
            val (email, role) = identity()
            val old = detail(id)
            ReportPolicy.transition(role, old.state, next, note, receipt)
            check(db.insertWithOnConflict("workflow", null, ContentValues().apply {
                put("report_key", id); put("state", next.name)
                put("institution", institution ?: old.institution); put("receipt", receipt ?: old.receipt)
                put("received_at", receivedAt ?: old.receivedAt)
            }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE) != -1L) { "No se pudo guardar el estado" }
            db.insertOrThrow("events", null, ContentValues().apply {
                put("report_key", id); put("old_state", old.state.name); put("new_state", next.name)
                put("at", System.currentTimeMillis()); put("actor", email); put("note", note.trim())
            })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun institutions(client: InstitutionGateway): List<Institution> {
        check(identity().second == Role.ADMINISTRADOR) { "No autorizado" }
        return client.institutions()
    }
    fun institutionClient(context: Context): InstitutionClient {
        val (email, role) = identity()
        check(role == Role.ADMINISTRADOR) { "No autorizado" }
        return InstitutionClient(context, ModerationClient.sessionToken(email))
    }
    fun send(id: String, institution: Institution, client: InstitutionGateway) = synchronized(sendLock) {
        check(identity().second == Role.ADMINISTRADOR) { "No autorizado" }
        val report = detail(id)
        check(report.state == ReportState.APROBADO) { "Solo se envían reportes aprobados" }
        require(report.report.category in institution.categories) { "Institución incompatible" }
        // Pin destination before network IO: a lost response may already have committed remotely.
        val db = store.database.writableDatabase
        val pinned = db.rawQuery("SELECT institution FROM attempts WHERE report_key=? LIMIT 1", arrayOf(id)).use { if(it.moveToFirst()) it.getString(0) else null }
        require(pinned == null || pinned == institution.id) { "Reintenta con el destinatario original: $pinned" }
        attempt(id, institution.id, "INICIADO")
        try {
            val incident = report.report
            val receipt = client.send(
                if (incident.hasRemotePhoto) incident.copy(photoPath = photoFile(incident)?.absolutePath) else incident,
                institution.id
            )
            change(id, ReportState.CANALIZADO, "Recepción confirmada por API simulada", institution.name, receipt.id, receipt.at)
            attempt(id, institution.id, "RECIBIDO ${receipt.id}")
        } catch (e: Exception) {
            attempt(id, institution.id, "ERROR ${e.javaClass.simpleName}: ${e.message?.take(200)}")
            throw e
        }
    }
    private fun attempt(id: String, institution: String, result: String) {
        store.database.writableDatabase.insertOrThrow("attempts", null, ContentValues().apply {
            put("report_key", id); put("institution", institution); put("at", System.currentTimeMillis()); put("result", result)
        })
    }
    fun attempts(id: String): List<String> {
        check(identity().second == Role.ADMINISTRADOR)
        detail(id)
        return store.database.readableDatabase.rawQuery("SELECT at,institution,result FROM attempts WHERE report_key=? ORDER BY id", arrayOf(id)).use { c ->
            buildList { while(c.moveToNext()) add("${java.util.Date(c.getLong(0))} · ${c.getString(1)} · ${c.getString(2)}") }
        }
    }
    fun nearby(latitude: Double, longitude: Double, radius: Int): List<NearbyIncident> {
        val (email, _) = identity()
        require(GeoProjection.validCoordinates(latitude, longitude)) { "Ubicación no válida" }
        require(radius in listOf(100, 500, 1000)) { "Radio no válido" }
        val shared = NearbySource(store).nearby(latitude, longitude, radius)
        val own = ownApprovedIncidents(email).map {
            NearbyIncident(it, GeoProjection.relative(latitude, longitude, it.latitude, it.longitude))
        }.filter { it.position.distance <= radius }
        return (own + shared).distinctBy { it.incident.id }
            .sortedWith(compareBy<NearbyIncident> { it.position.distance }.thenBy { it.incident.id }).take(20)
    }
    private fun ownApprovedIncidents(email: String): List<PublicIncident> = store.getAll()
        .filter { it.userEmail == email }
        .mapNotNull { report ->
            val state = tracking(report).state
            val latitude = report.latitude ?: return@mapNotNull null
            val longitude = report.longitude ?: return@mapNotNull null
            if (state !in listOf(ReportState.APROBADO, ReportState.CANALIZADO) ||
                !GeoProjection.validCoordinates(latitude, longitude)) return@mapNotNull null
            PublicIncident(report.id, report.category, latitude, longitude, state.name,
                report.description.ifBlank { "Sin descripción adicional." }, report.createdAt,
                report.locationConfirmed, isOwn = true)
        }

    /** Recheck ownership and approval when opening a nearby marker. */
    fun nearbyDetail(id: String): PublicIncident {
        val (email, _) = identity()
        return ownApprovedIncidents(email).firstOrNull { it.id == id }
            ?: NearbySource(store).detail(id)
    }
    /** Devuelve únicamente información pública para elegir manualmente sin sensores ni GPS. */
    fun sharedIncidents(): List<PublicIncident> { identity(); return NearbySource(store).available() }
    fun sharedDetail(id: String): PublicIncident {
        identity()
        return NearbySource(store).detail(id)
    }
    fun canReadPrivateDetail(id: String): Boolean {
        val (email, role) = identity()
        return store.database.readableDatabase.rawQuery("SELECT payload FROM reports WHERE report_key=?", arrayOf(id)).use { c ->
            c.moveToFirst() && ReportPolicy.canRead(role, email, org.json.JSONObject(c.getString(0)).optString("user_email"))
        }
    }
    fun visibility(id: String): SharedVisibility {
        check(identity().second == Role.ADMINISTRADOR) { "No autorizado" }
        detail(id)
        return store.database.readableDatabase.rawQuery("SELECT enabled,public_description FROM shared_visibility WHERE report_key=?", arrayOf(id)).use { c ->
            if(c.moveToFirst()) SharedVisibility(c.getInt(0)==1,c.getString(1)) else SharedVisibility(false, "")
        }
    }
    fun setSharedVisibility(id: String, enabled: Boolean, publicDescription: String = "") {
        val db = store.database.writableDatabase
        db.beginTransaction()
        try {
            check(identity().second == Role.ADMINISTRADOR) { "No autorizado" }
            val row = detail(id)
            if(enabled) {
                require(row.state in listOf(ReportState.APROBADO, ReportState.CANALIZADO)) { "Solo se comparten reportes aprobados o canalizados" }
                require(GeoProjection.validCoordinates(row.report.latitude ?: Double.NaN, row.report.longitude ?: Double.NaN)) { "El reporte no tiene coordenadas válidas" }
                require(publicDescription.trim().length in 1..1000) { "Escribe una descripción pública de hasta 1000 caracteres" }
            }
            db.insertWithOnConflict("shared_visibility", null, ContentValues().apply {
                put("report_key", id); put("enabled", if(enabled) 1 else 0)
                put("public_description", if(enabled) publicDescription.trim() else "")
            }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    companion object {
        private val sendLock = Any()
        private val syncLock = Any()
    }
}
