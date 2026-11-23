package com.example.georeport.data

import android.content.Context
import android.content.ContentValues
import com.example.georeport.domain.*

data class Tracking(val report: IncidentReport, val state: ReportState, val institution: String?, val receipt: String?, val receivedAt: String?)
enum class ReportSaveResult { FAILED, LOCAL_ONLY, SYNCED }

data class ReportEvent(val from: String, val to: String, val at: Long, val actor: String, val note: String)

/** Conserva el almacenamiento local; las aprobaciones y rechazos se autorizan en el servidor. */
class ReportService internal constructor(private val users: UserStore, private val store: ReportStore) {
    constructor(context: Context) : this(UserStore(context), ReportStore(context))
    private fun identity() = checkNotNull(users.sessionIdentity()) { "Inicia sesión nuevamente" }
    fun list(): List<Tracking> {
        val (email, role) = identity()
        return store.getAll().filter { ReportPolicy.canRead(role, email, it.userEmail) }.map { tracking(it) }
    }
    fun detail(id: String): Tracking = list().firstOrNull { it.report.id == id }
        ?: error("Reporte no disponible para esta sesión")
    private fun tracking(report: IncidentReport): Tracking = store.database.readableDatabase.rawQuery(
        "SELECT state,institution,receipt,received_at FROM workflow WHERE report_key=?", arrayOf(report.id)
    ).use { c ->
        if (!c.moveToFirst()) Tracking(report, ReportState.ENVIADO, null, null, null)
        else Tracking(report, ReportState.valueOf(c.getString(0)), c.getString(1), c.getString(2), c.getString(3))
    }
    /** Valida y guarda el reporte local antes de intentar sincronizar sus metadatos. */
    fun create(report: IncidentReport): Boolean = createWithResult(report) != ReportSaveResult.FAILED

    fun createWithResult(report: IncidentReport): ReportSaveResult {
        val (email, role) = identity()
        check(role == Role.CIUDADANO && report.userEmail == email) { "No autorizado" }
        require(IncidentTypes.accepts(report.category)) { "Tipo de incidencia inválido" }
        if (!store.save(report)) return ReportSaveResult.FAILED
        // Conserva el reporte en el teléfono si el servidor no confirma sus metadatos.
        return if (ModerationClient.connected(email) && runCatching { ModerationClient.sync(report) }.isSuccess) {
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
    /** Reintenta metadatos locales; repetir la sincronización no genera decisiones ni correos. */
    fun synchronize() {
        val (email, role) = identity()
        if(role == Role.CIUDADANO && ModerationClient.connected(email)) {
            store.getAll().filter { it.userEmail == email }.forEach { ModerationClient.sync(it) }
        } else if (role == Role.ADMINISTRADOR) {
            ModerationClient.sessionToken(email)
            store.getAll().forEach { ModerationClient.importReport(it) }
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
    private fun applyDecision(id: String, result: org.json.JSONObject) {
        check(identity().second == Role.ADMINISTRADOR) { "No autorizado" }
        val event = result.getString("id")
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
            val receipt = client.send(report.report, institution.id)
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
        identity()
        return NearbySource(store).nearby(latitude, longitude, radius)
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
    companion object { private val sendLock = Any() }
}
