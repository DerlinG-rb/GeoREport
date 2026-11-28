package com.example.georeport.data

import android.content.Context
import android.content.SharedPreferences
import com.example.georeport.notifications.ApprovalInbox
import com.example.georeport.notifications.ApprovalNotificationJob
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Caché local de perfil y sesión. El flujo de la app autentica contra el servidor.
 * register/login se conservan para herramientas y pruebas del formato local anterior.
 * Las contraseñas nunca se guardan en texto plano: se usa una sal aleatoria
 * y un hash SHA-256 iterado.
 */
class UserStore(context: Context) {
    init { ModerationClient.initialize(context) }

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Comprueba si el correo normalizado figura en la copia local de cuentas. */
    fun isEmailRegistered(email: String): Boolean = readUsers().has(normalize(email))

    /** Crea una cuenta en el almacenamiento local con un verificador de contraseña. */
    fun register(fullName: String, email: String, phone: String, password: String): Boolean {
        val key = normalize(email)
        val users = readUsers()
        if (users.has(key)) return false

        val salt = generateSalt()
        users.put(
            key,
            JSONObject().apply {
                put(KEY_NAME, fullName)
                put(KEY_PHONE, phone)
                put(KEY_SALT, salt)
                put(KEY_HASH, hashPassword(password, salt))
            }
        )
        return prefs.edit().putString(KEY_USERS, users.toString()).commit()
    }

    /** Comprueba el verificador local de una cuenta y registra la sesión si coincide. */
    fun login(email: String, password: String): Boolean {
        val user = readUsers().optJSONObject(normalize(email)) ?: return false
        val salt = user.optString(KEY_SALT)
        val expectedHash = user.optString(KEY_HASH)
        if (salt.isEmpty() || expectedHash.isEmpty()) return false

        val actualHash = hashPassword(password, salt)
        return MessageDigest.isEqual(
            expectedHash.toByteArray(Charsets.UTF_8),
            actualHash.toByteArray(Charsets.UTF_8)
        )
    }

    /** Lee el nombre guardado para el correo indicado. */
    fun getUserName(email: String): String? =
        readUsers().optJSONObject(normalize(email))?.optString(KEY_NAME)?.takeIf { it.isNotBlank() }

    /** Obtiene el número de celular guardado para la sesión actual. */
    fun getSessionPhone(): String = readUsers().optJSONObject(getSessionEmail().orEmpty())?.optString(KEY_PHONE).orEmpty()

    /** Solo conserva una copia del perfil público; la autenticación pertenece al servidor. */
    fun cacheServerProfile(profile: JSONObject): Boolean {
        val email = normalize(profile.getString("email"))
        val role = profile.getString("role")
        require(role in listOf("CIUDADANO", "ADMINISTRADOR"))
        val users = readUsers()
        users.put(email, JSONObject().put(KEY_NAME, profile.optString("name"))
            .put(KEY_PHONE, profile.optString("phone")).put("role", role).put("server", true))
        return prefs.edit().putString(KEY_USERS, users.toString()).commit()
    }

    /** Inicia sesión contra el servidor y guarda la identidad devuelta en el dispositivo. */
    fun loginServer(email: String, password: String) {
        val profile = ModerationClient.login(email, password)
        check(cacheServerProfile(profile)) { "No se pudo guardar el perfil en el dispositivo" }
        check(prefs.edit().putString(KEY_SESSION, normalize(profile.getString("email"))).commit()) { "No se pudo guardar la sesión" }
    }

    /** Solicita el registro de una cuenta en el servidor usando los datos del formulario. */
    fun registerServer(name: String, email: String, phone: String, password: String) {
        ModerationClient.register(name.trim(), normalize(email), phone.trim(), password)
    }

    /** Actualiza la copia local del perfil con los datos del servidor. */
    fun refreshProfile() {
        ModerationClient.sessionToken(checkNotNull(getSessionEmail()))
        check(cacheServerProfile(ModerationClient.profile()))
    }

    /** Guarda los cambios de perfil en el servidor y actualiza la copia local. */
    fun updateProfile(name: String, phone: String): Boolean {
        require(name.trim().isNotEmpty() && AuthValidator.isValidPhone(phone))
        ModerationClient.sessionToken(checkNotNull(getSessionEmail()))
        return cacheServerProfile(ModerationClient.updateProfile(name.trim(), phone.trim()))
    }

    /** Registra el correo normalizado de la cuenta activa. */
    fun saveSession(email: String) {
        prefs.edit().putString(KEY_SESSION, normalize(email)).apply()
    }

    /** Lee el correo asociado a la sesión local. */
    fun getSessionEmail(): String? =
        prefs.getString(KEY_SESSION, null)?.takeIf { it.isNotBlank() }

    /** Devuelve el correo y el rol registrados para una sesión que tiene un perfil local válido. */
    fun sessionIdentity(): Pair<String, com.example.georeport.domain.Role>? {
        val email = getSessionEmail() ?: return null
        val user = readUsers().optJSONObject(email) ?: return null
        val role = runCatching {
            com.example.georeport.domain.Role.valueOf(user.optString("role", "CIUDADANO"))
        }.getOrNull() ?: return null
        return email to role
    }

    /** Cierra la sesión local y descarta la credencial remota en memoria. */
    fun clearSession() {
        ModerationClient.logout()
        prefs.edit().remove(KEY_SESSION).apply()
        ApprovalNotificationJob.cancel(appContext)
        ApprovalInbox(appContext).dismissNotification()
    }

    /** Recupera el contenido JSON de las cuentas almacenadas en preferencias. */
    private fun readUsers(): JSONObject {
        val raw = prefs.getString(KEY_USERS, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (e: Exception) {
            JSONObject()
        }
    }

    /** Normaliza el correo para usarlo como clave de búsqueda en las preferencias. */
    private fun normalize(email: String): String = email.trim().lowercase()

    /** Genera un valor aleatorio para el verificador de contraseña local. */
    private fun generateSalt(): String {
        val bytes = ByteArray(SALT_SIZE)
        SecureRandom().nextBytes(bytes)
        return bytes.toHex()
    }

    /** Calcula el verificador usado por las cuentas locales compatibles. */
    private fun hashPassword(password: String, salt: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var result = digest.digest((salt + password).toByteArray(Charsets.UTF_8))
        repeat(HASH_ITERATIONS - 1) {
            result = digest.digest(result)
        }
        return result.toHex()
    }

    /** Convierte los bytes en una representación hexadecimal. */
    private fun ByteArray.toHex(): String = joinToString("") { byte ->
        "%02x".format(byte.toInt() and 0xFF)
    }

    private companion object {
        const val PREFS_NAME = "georeport_users"
        const val KEY_USERS = "users"
        const val KEY_SESSION = "session_email"
        const val KEY_NAME = "name"
        const val KEY_PHONE = "phone"
        const val KEY_SALT = "salt"
        const val KEY_HASH = "hash"
        const val SALT_SIZE = 16
        const val HASH_ITERATIONS = 10_000
    }
}
