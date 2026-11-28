package com.example.georeport.data

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.example.georeport.domain.ReportState
import org.json.JSONArray
import org.json.JSONObject

data class IncidentReport(
    val ticket: Int,
    val userEmail: String,
    val category: String,
    val description: String,
    val location: String,
    val latitude: Double?,
    val longitude: Double?,
    val photoPath: String?,
    val createdAt: Long,
    val id: String = java.util.UUID.randomUUID().toString(),
    val locationConfirmed: Boolean = false,
    val hasRemotePhoto: Boolean = false
)

/** Incremental, transactional persistence. Call disk operations on Dispatchers.IO. */
class ReportStore internal constructor(internal val database: Database) {
    constructor(context: Context) : this(database(context.applicationContext))

    /** Inserta el reporte y sus índices locales dentro de una transacción. */
    fun save(report: IncidentReport): Boolean = try {
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            insertReport(db, report)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        true
    } catch (_: Exception) {
        false
    }

    /** Recupera todos los reportes locales en el orden en que se almacenaron. */
    fun getAll(): List<IncidentReport> =
        database.readableDatabase.rawQuery("SELECT payload FROM reports ORDER BY id", null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(JSONObject(cursor.getString(0)).toIncidentReport())
            }
        }

    /** Busca un reporte local por su identificador estable. */
    internal fun find(id: String): IncidentReport? =
        database.readableDatabase.rawQuery("SELECT payload FROM reports WHERE report_key=?", arrayOf(id)).use { cursor ->
            if (cursor.moveToFirst()) JSONObject(cursor.getString(0)).toIncidentReport() else null
        }

    /** Lee una fila por reporte con atención en el período y ordena por la última intervención. */
    internal fun handledReports(from: Long, through: Long): List<HandledReport> =
        database.readableDatabase.rawQuery(
            """SELECT r.payload, w.state, w.institution, w.receipt, recent.handled_at
                FROM (
                    SELECT report_key, MAX(at) AS handled_at FROM events
                    WHERE new_state IN ('APROBADO', 'RECHAZADO', 'CANALIZADO', 'RESUELTO')
                        AND at BETWEEN ? AND ?
                    GROUP BY report_key
                ) recent
                JOIN reports r ON r.report_key = recent.report_key
                JOIN workflow w ON w.report_key = recent.report_key
                ORDER BY recent.handled_at DESC, r.report_key""",
            arrayOf(from.toString(), through.toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val report = JSONObject(cursor.getString(0)).toIncidentReport()
                    add(HandledReport(
                        code = "GR-${report.ticket}",
                        category = report.category,
                        createdAt = report.createdAt,
                        handledAt = cursor.getLong(4),
                        state = ReportState.valueOf(cursor.getString(1)),
                        institution = cursor.getString(2).orEmpty(),
                        receipt = cursor.getString(3).orEmpty()
                    ))
                }
            }
        }

    /** Lee el registro completo y la última atención de cada reporte en una sola consulta. */
    internal fun reportRegister(): List<ReportRegisterEntry> =
        database.readableDatabase.rawQuery(
            """SELECT r.payload, w.state, w.institution, w.receipt, attention.handled_at
                FROM reports r
                LEFT JOIN workflow w ON w.report_key = r.report_key
                LEFT JOIN (
                    SELECT report_key, MAX(at) AS handled_at FROM events
                    WHERE new_state IN ('APROBADO', 'RECHAZADO', 'CANALIZADO', 'RESUELTO')
                    GROUP BY report_key
                ) attention ON attention.report_key = r.report_key""",
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val report = JSONObject(cursor.getString(0)).toIncidentReport()
                    add(ReportRegisterEntry(
                        code = "GR-${report.ticket}",
                        category = report.category,
                        createdAt = report.createdAt,
                        handledAt = if (cursor.isNull(4)) null else cursor.getLong(4),
                        state = cursor.getString(1)?.let(ReportState::valueOf) ?: ReportState.ENVIADO,
                        institution = cursor.getString(2).orEmpty(),
                        receipt = cursor.getString(3).orEmpty()
                    ))
                }
            }.sortedByDescending { it.createdAt }
        }

    /** Crea o actualiza la copia local de un reporte remoto y conserva la fotografía privada que corresponda. */
    internal fun cacheRemote(report: IncidentReport) {
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            val previous = find(report.id)
            if (previous == null) {
                insertReport(db, report)
            } else {
                val cached = report.copy(photoPath = previous.photoPath.takeIf { previous.userEmail == report.userEmail })
                if (cached != previous) {
                    db.update("reports", ContentValues().apply {
                        put("payload", cached.toJson().toString())
                        put("photo_path", cached.photoPath)
                    }, "report_key=?", arrayOf(cached.id))
                    indexReport(db, cached)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Cuenta los reportes almacenados en la base local. */
    fun count(): Int = database.readableDatabase.rawQuery("SELECT COUNT(*) FROM reports", null).use {
        it.moveToFirst()
        it.getInt(0)
    }

    /** Comprueba si algún reporte todavía referencia el archivo fotográfico indicado. */
    fun usesPhoto(path: String): Boolean = database.readableDatabase.rawQuery(
        "SELECT 1 FROM reports WHERE photo_path = ? LIMIT 1", arrayOf(path)
    ).use { it.moveToFirst() }

    internal class Database(private val context: Context) :
        SQLiteOpenHelper(context, "georeport_reports.db", null, 4) {
        /** Crea las tablas e índices cuando Android inicializa la base de reportes. */
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE reports (id INTEGER PRIMARY KEY, payload TEXT NOT NULL, photo_path TEXT, report_key TEXT)")
            db.execSQL("CREATE INDEX reports_photo ON reports(photo_path)")
            db.execSQL("CREATE TABLE migrations (name TEXT PRIMARY KEY)")
            createSharedTables(db)
        }

        /** Migra de forma aditiva preservando reportes, estados e índices históricos. */
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if(oldVersion < 2) db.execSQL("ALTER TABLE reports ADD COLUMN report_key TEXT")
            createSharedTables(db)
            db.rawQuery("SELECT id,payload,report_key FROM reports", null).use { c ->
                while(c.moveToNext()) {
                    val report = JSONObject(c.getString(1)).toIncidentReport().let {
                        if(c.isNull(2)) it else it.copy(id = c.getString(2))
                    }
                    db.update("reports", ContentValues().apply {
                        put("report_key", report.id); put("payload", report.toJson().toString())
                    }, "id=?", arrayOf(c.getLong(0).toString()))
                    indexReport(db, report)
                }
            }
        }

        /** Migra los reportes de preferencias antiguas a SQLite y retira la copia anterior tras confirmar los cambios. */
        override fun onOpen(db: SQLiteDatabase) {
            super.onOpen(db)
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            // A corrupt legacy file fails closed: never overwrite it with an empty collection.
            db.beginTransaction()
            try {
                val migrated = db.rawQuery("SELECT 1 FROM migrations WHERE name = 'preferences'", null)
                    .use { it.moveToFirst() }
                if (!migrated) {
                    val reports = JSONArray(prefs.getString(KEY_REPORTS, null) ?: "[]")
                    for (index in 0 until reports.length()) {
                        insertReport(db, reports.getJSONObject(index).toIncidentReport())
                    }
                    db.execSQL("INSERT INTO migrations(name) VALUES ('preferences')")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            // Only remove the old copy after the transaction is durable.
            if (prefs.contains(KEY_REPORTS)) prefs.edit().remove(KEY_REPORTS).commit()
        }
    }

    private companion object {
    /** Crea estructuras compartidas y registro de decisiones remotas sin borrar datos. */
    fun createSharedTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS server_decisions (event_id TEXT PRIMARY KEY,report_key TEXT UNIQUE NOT NULL)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS reports_key ON reports(report_key)")
        db.execSQL("CREATE TABLE IF NOT EXISTS workflow (report_key TEXT PRIMARY KEY,state TEXT NOT NULL,institution TEXT,receipt TEXT,received_at TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS events (id INTEGER PRIMARY KEY,report_key TEXT,old_state TEXT,new_state TEXT,at INTEGER,actor TEXT,note TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS attempts (id INTEGER PRIMARY KEY,report_key TEXT,institution TEXT,at INTEGER,result TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS report_locations (report_key TEXT PRIMARY KEY,category TEXT,latitude REAL,longitude REAL,created_at INTEGER,confirmed INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX IF NOT EXISTS locations_coordinates ON report_locations(latitude,longitude)")
        db.execSQL("CREATE TABLE IF NOT EXISTS shared_visibility (report_key TEXT PRIMARY KEY,enabled INTEGER NOT NULL DEFAULT 0,public_description TEXT NOT NULL DEFAULT '')")
    }
    /** Escribe el reporte serializado y actualiza sus datos de seguimiento e índice geográfico. */
    fun insertReport(db: SQLiteDatabase, report: IncidentReport) {
        db.insertOrThrow("reports", null, ContentValues().apply {
            put("payload", report.toJson().toString()); put("photo_path", report.photoPath); put("report_key", report.id)
        })
        indexReport(db, report)
    }
    /** Actualiza el índice geográfico conservando el flujo existente del reporte. */
    fun indexReport(db: SQLiteDatabase, report: IncidentReport) {
        db.insertWithOnConflict("workflow", null, ContentValues().apply {
            put("report_key", report.id); put("state", "ENVIADO")
        }, SQLiteDatabase.CONFLICT_IGNORE)
        val lat = report.latitude ?: return
        val lon = report.longitude ?: return
        if(!com.example.georeport.domain.GeoProjection.validCoordinates(lat, lon)) return
        db.insertWithOnConflict("report_locations", null, ContentValues().apply {
            put("report_key", report.id); put("category", report.category)
            put("latitude", lat); put("longitude", lon); put("created_at", report.createdAt)
            put("confirmed", if(report.locationConfirmed) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    /** Serializa el reporte con los campos usados en el almacenamiento local. */
    fun IncidentReport.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("location_confirmed", locationConfirmed)
        put("has_remote_photo", hasRemotePhoto)
        put(KEY_TICKET, ticket)
        put(KEY_USER_EMAIL, userEmail)
        put(KEY_CATEGORY, category)
        put(KEY_DESCRIPTION, description)
        put(KEY_LOCATION, location)
        latitude?.let { put(KEY_LATITUDE, it) }
        longitude?.let { put(KEY_LONGITUDE, it) }
        photoPath?.let { put(KEY_PHOTO_PATH, it) }
        put(KEY_CREATED_AT, createdAt)
    }

    /** Convierte un registro JSON en un reporte y aplica valores compatibles con datos históricos. */
    fun JSONObject.toIncidentReport(): IncidentReport = IncidentReport(
        ticket = optInt(KEY_TICKET),
        userEmail = optString(KEY_USER_EMAIL),
        category = optString(KEY_CATEGORY),
        description = optString(KEY_DESCRIPTION),
        location = optString(KEY_LOCATION),
        latitude = if (has(KEY_LATITUDE)) optDouble(KEY_LATITUDE) else null,
        longitude = if (has(KEY_LONGITUDE)) optDouble(KEY_LONGITUDE) else null,
        photoPath = optString(KEY_PHOTO_PATH).takeIf { it.isNotBlank() },
        createdAt = optLong(KEY_CREATED_AT),
        id = optString("id").takeIf { it.isNotBlank() } ?: java.util.UUID.randomUUID().toString(),
        locationConfirmed = optBoolean("location_confirmed", false),
        hasRemotePhoto = optBoolean("has_remote_photo", false)
    )

        // The production constructor passes only applicationContext, never an Activity.
        @android.annotation.SuppressLint("StaticFieldLeak")
        @Volatile private var instance: Database? = null
        /** Reutiliza el gestor SQLite creado con el contexto de la aplicación. */
        fun database(context: Context): Database = instance ?: synchronized(this) {
            instance ?: Database(context).also { instance = it }
        }

        const val PREFS_NAME = "georeport_reports"
        const val KEY_REPORTS = "reports"
        const val KEY_TICKET = "ticket"
        const val KEY_USER_EMAIL = "user_email"
        const val KEY_CATEGORY = "category"
        const val KEY_DESCRIPTION = "description"
        const val KEY_LOCATION = "location"
        const val KEY_LATITUDE = "latitude"
        const val KEY_LONGITUDE = "longitude"
        const val KEY_PHOTO_PATH = "photo_path"
        const val KEY_CREATED_AT = "created_at"
    }
}
