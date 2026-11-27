package com.example.georeport.data

import android.util.Base64
import android.util.Base64OutputStream
import com.example.georeport.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Autenticación con la cuenta de la app; no incluye credenciales de integración en el APK. */
object ModerationClient {
    @Volatile private var token: String? = null
    @Volatile private var email: String? = null
    @Volatile private var expiresAt: Long = Long.MAX_VALUE
    private var session: ServerSession? = null

    @Synchronized fun initialize(context: android.content.Context) {
        if (session != null) return
        session = ServerSession(context)
        val saved = session?.load() ?: return
        if (saved.optString("url") == BuildConfig.INSTITUTION_URL && saved.optLong("expires_at") > System.currentTimeMillis()) {
            token = saved.getString("token"); email = saved.getString("email"); expiresAt = saved.getLong("expires_at")
        } else session?.clear()
    }

    fun register(name: String, actor: String, phone: String, password: String): JSONObject = request(
        "/register", JSONObject().put("name", name).put("email", actor).put("phone", phone).put("password", password),
        secret = null, authenticated = false
    )

    fun requestPasswordReset(email: String) {
        request("/password/forgot", JSONObject().put("email", email), secret = null, authenticated = false)
    }

    fun resetPassword(email: String, code: String, password: String) {
        val body = JSONObject().put("email", email).put("code", code).put("password", password)
        request("/password/reset", body, secret = null, authenticated = false)
    }

    fun profile(): JSONObject = request("/profile")
    fun updateProfile(name: String, phone: String): JSONObject = request(
        "/profile", JSONObject().put("name", name).put("phone", phone)
    )

    @Synchronized fun login(actor: String, password: String, role: String? = null): JSONObject {
        val result = request("/login", JSONObject().put("email", actor).put("password", password), secret = null, authenticated = false)
        check(result.getString("email").equals(actor, ignoreCase = true) && (role == null || result.getString("role") == role)) { "La cuenta del servidor no corresponde a esta sesión" }
        check(result.getString("role") in listOf("CIUDADANO", "ADMINISTRADOR")) { "Rol de cuenta inválido" }
        result.put("url", BuildConfig.INSTITUTION_URL)
        session?.save(result)
        token = result.getString("token"); email = actor.trim().lowercase(); expiresAt = result.getLong("expires_at")
        return result
    }

    @Synchronized fun sessionToken(actor: String): String {
        check(connected(actor)) { "La sesión del servidor expiró. Cierra sesión e inicia nuevamente" }
        return checkNotNull(token)
    }

    /** Vincula una credencial provisionada al usuario local tras consultar la cuenta del servidor. */
    @Synchronized fun connect(secret: String, expectedEmail: String, expectedRole: String) {
        val account = request("/session", secret = secret)
        require(account.optString("email").equals(expectedEmail, ignoreCase = true) && account.optString("role") == expectedRole) {
            "La cuenta del servidor no corresponde a esta sesión"
        }
        token = secret; email = expectedEmail; expiresAt = Long.MAX_VALUE
    }

    /** Comprueba que la sesión en memoria pertenece al usuario actual. */
    fun connected(actor: String) = token != null && email == actor && expiresAt > System.currentTimeMillis()

    /** Descarta credenciales al cerrar sesión. */
    @Synchronized fun disconnect() { token = null; email = null; session?.clear() }

    fun logout() {
        val previous = token
        disconnect()
        if (previous != null) Thread {
            runCatching { request("/logout", JSONObject(), secret = previous) }
        }.apply { isDaemon = true; start() }
    }

    fun importReport(report: IncidentReport) {
        request("/import", JSONObject().put("id", report.id).put("category", report.category)
            .put("created_at", report.createdAt).put("email", report.userEmail))
    }

    /** Envía el reporte y su evidencia en una sola operación idempotente. */
    fun sync(report: IncidentReport, photo: File?, secret: String) {
        val body = JSONObject()
            .put("id", report.id).put("category", report.category).put("created_at", report.createdAt)
            .put("ticket", report.ticket).put("description", report.description).put("location", report.location)
            .put("latitude", report.latitude ?: JSONObject.NULL).put("longitude", report.longitude ?: JSONObject.NULL)
            .put("location_confirmed", report.locationConfirmed)
        if (photo == null) {
            request("/reports", body, secret)
            return
        }
        val size = photo.length()
        require(size in 1..PhotoStorage.MAX_IMAGE_BYTES) { "Fotografía inválida" }
        val prefix = (body.toString().dropLast(1) + ",\"photo\":\"").toByteArray(Charsets.UTF_8)
        val suffix = "\"}".toByteArray(Charsets.UTF_8)
        exchange("/reports", secret, true) { connection ->
            prepareJsonPost(connection)
            connection.setFixedLengthStreamingMode(prefix.size + ((size + 2) / 3) * 4 + suffix.size)
            connection.outputStream.use { output ->
                output.write(prefix)
                Base64OutputStream(output, Base64.NO_WRAP or Base64.NO_CLOSE).use { encoded ->
                    photo.inputStream().use { it.copyTo(encoded) }
                }
                output.write(suffix)
            }
            response(connection, secret).close()
        }
    }

    fun history(secret: String): JSONArray = request("/reports", secret = secret).getJSONArray("reports")

    fun downloadPhoto(id: String, destination: File, secret: String) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,100}")))
        exchange("/reports/$id/photo", secret, true) { connection ->
            response(connection, secret).use { input ->
                val length = connection.contentLengthLong
                check(length in 1..PhotoStorage.MAX_IMAGE_BYTES) { "Tamaño de fotografía inválido" }
                destination.outputStream().use { output ->
                    check(input.copyTo(output) == length) { "Fotografía incompleta" }
                }
            }
        }
    }

    /** Solicita una decisión idempotente; solo el servidor determina administrador y destinatario. */
    fun decide(id: String, state: String, reason: String): JSONObject = request(
        "/reports/$id/decision", JSONObject().put("state", state).put("reason", reason.trim())
    )

    /** Consulta el resultado persistido aunque se haya perdido la respuesta original. */
    fun inbox(): JSONObject = request("/inbox")
    fun readNotification(id: String): JSONObject = request("/inbox/$id/read", JSONObject())

    fun status(id: String): JSONObject = request("/reports/$id")

    /** Reprograma el evento existente con la misma clave de idempotencia. */
    fun retry(id: String): JSONObject = request("/reports/$id/retry", JSONObject())

    /** Ejecuta JSON por HTTPS, sin redirecciones ni persistencia de secretos. */
    private fun request(path: String, body: JSONObject? = null, secret: String? = token, authenticated: Boolean = true): JSONObject =
        exchange(path, secret, authenticated) { connection ->
            if (body != null) {
                prepareJsonPost(connection)
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            JSONObject(response(connection, secret).bufferedReader().use { it.readText() })
        }

    private fun prepareJsonPost(connection: HttpURLConnection) {
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
    }

    private fun response(connection: HttpURLConnection, secret: String?): java.io.InputStream {
        val code = connection.responseCode
        if (code in 200..299) return connection.inputStream
        if (code == 401 && secret != null) synchronized(this) {
            if (secret == token) disconnect()
        }
        val message = runCatching {
            val body = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: "{}"
            JSONObject(body).optString("error")
        }.getOrNull()
        throw ServerException(code, message?.takeIf { it.isNotBlank() } ?: "Servidor no disponible (HTTP $code)")
    }

    private inline fun <T> exchange(path: String, secret: String?, authenticated: Boolean, block: (HttpURLConnection) -> T): T {
        if (authenticated) require(!secret.isNullOrBlank()) { "Inicia sesión nuevamente para acceder al servidor" }
        val url = URL(BuildConfig.INSTITUTION_URL.trimEnd('/') + "/moderation" + path)
        require(url.protocol == "https" || (BuildConfig.DEBUG && url.protocol == "http")) { "Se requiere HTTPS" }
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000; connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            if (authenticated) connection.setRequestProperty("Authorization", "Bearer $secret")
            return block(connection)
        } finally { connection.disconnect() }
    }
}

class ServerException(val status: Int, message: String) : IllegalStateException(message)
