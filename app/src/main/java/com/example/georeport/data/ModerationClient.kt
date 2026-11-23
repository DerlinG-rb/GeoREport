package com.example.georeport.data

import com.example.georeport.BuildConfig
import org.json.JSONObject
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

    fun sessionToken(actor: String): String {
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

    /** Sincroniza metadatos; el servidor obtiene el autor a partir de la credencial. */
    fun sync(report: IncidentReport) {
        request("/reports", JSONObject().put("id", report.id).put("category", report.category).put("created_at", report.createdAt))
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
    private fun request(path: String, body: JSONObject? = null, secret: String? = token, authenticated: Boolean = true): JSONObject {
        if (authenticated) require(!secret.isNullOrBlank()) { "Inicia sesión nuevamente para acceder al servidor" }
        val url = URL(BuildConfig.INSTITUTION_URL.trimEnd('/') + "/moderation" + path)
        require(url.protocol == "https" || (BuildConfig.DEBUG && url.protocol == "http")) { "Se requiere HTTPS" }
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000; connection.readTimeout = 20_000
            connection.instanceFollowRedirects = false
            if (authenticated) connection.setRequestProperty("Authorization", "Bearer $secret")
            if(body != null) {
                connection.requestMethod = "POST"; connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if(code in 200..299) connection.inputStream else connection.errorStream
            val result = JSONObject(stream?.bufferedReader()?.use { it.readText() } ?: "{}")
            if (code == 401 && authenticated && secret == token) disconnect()
            if (code !in 200..299) throw ServerException(code, result.optString("error", "Servidor no disponible: HTTP $code"))
            return result
        } finally { connection.disconnect() }
    }
}

class ServerException(val status: Int, message: String) : IllegalStateException(message)
