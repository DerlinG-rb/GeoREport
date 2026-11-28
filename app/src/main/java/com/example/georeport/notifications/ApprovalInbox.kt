package com.example.georeport.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.georeport.R
import com.example.georeport.data.ModerationClient
import com.example.georeport.ui.home.HomeActivity
import org.json.JSONArray

internal class ApprovalInbox(context: Context) {
    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences("citizen_inbox", Context.MODE_PRIVATE)
    private val manager = this.context.getSystemService(NotificationManager::class.java)

    /** Recupera la última copia disponible de la bandeja de esta cuenta. */
    fun cached(email: String): JSONArray = runCatching {
        JSONArray(prefs.getString(email, "[]"))
    }.getOrElse { JSONArray() }

    /** Descarga los avisos y publica únicamente los que aún no se mostraron en el teléfono. */
    fun refresh(email: String): Boolean = synchronized(refreshLock) {
        try {
            val token = ModerationClient.sessionToken(email)
            val prefix = "read:$email:"
            prefs.all.keys.filter { it.startsWith(prefix) && prefs.getBoolean(it, false) }.forEach { key ->
                runCatching { ModerationClient.readNotification(key.removePrefix(prefix), token) }
                    .onSuccess { prefs.edit().remove(key).apply() }
            }
            val items = ModerationClient.inbox(token).getJSONArray("items")
            synchronized(stateLock) {
                if (runCatching { ModerationClient.sessionToken(email) }.getOrNull() != token) return false
                val unread = mutableListOf<Pair<String, String>>()
                for (index in 0 until items.length()) {
                    val item = items.getJSONObject(index)
                    val id = item.getString("id")
                    if (prefs.getBoolean(prefix + id, false)) item.put("is_read", true)
                    if (!item.optBoolean("is_read")) unread += id to item.getString("message")
                }
                prefs.edit().putString(email, items.toString()).apply()
                publishUnread(email, unread)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Conserva el aviso leído en el dispositivo hasta poder confirmarlo en el servidor. */
    fun markRead(email: String, id: String) = synchronized(stateLock) {
        val items = cached(email)
        for (index in 0 until items.length()) {
            val item = items.getJSONObject(index)
            if (item.getString("id") == id) item.put("is_read", true)
        }
        prefs.edit().putBoolean("read:$email:$id", true).putString(email, items.toString()).apply()
    }

    /** Comprueba el permiso de Android y si el canal sigue habilitado. */
    fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)
    }

    /** Retira el aviso de la barra del sistema sin cambiar la bandeja del servidor. */
    fun dismissNotification() = synchronized(stateLock) { manager.cancel(NOTIFICATION_ID) }

    /** Agrupa las aprobaciones nuevas y registra las que ya se mostraron en este dispositivo. */
    @SuppressLint("MissingPermission")
    private fun publishUnread(email: String, unread: List<Pair<String, String>>) {
        val posted = prefs.getStringSet("posted:$email", emptySet()).orEmpty()
        val current = unread.mapTo(mutableSetOf()) { it.first }
        val retained = posted.intersect(current)
        val fresh = unread.filter { (id, _) -> id !in retained }
        if (fresh.isNotEmpty() && canNotify()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(NotificationChannel(
                    CHANNEL, context.getString(R.string.approval_channel_name), NotificationManager.IMPORTANCE_DEFAULT
                ))
            }
            val intent = Intent(context, HomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_OPEN_INBOX, true)
            val link = PendingIntent.getActivity(context, NOTIFICATION_ID, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val message = if (fresh.size == 1) fresh.first().second else
                context.resources.getQuantityString(R.plurals.approval_notification_summary, fresh.size, fresh.size)
            val title = if (fresh.size == 1) R.string.approval_notification_title else R.string.approval_channel_name
            manager.notify(NOTIFICATION_ID, NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notifications)
                .setContentTitle(context.getString(title))
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(link)
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .build())
            prefs.edit().putStringSet("posted:$email", current).apply()
        } else {
            if (unread.isEmpty()) manager.cancel(NOTIFICATION_ID)
            if (retained != posted) prefs.edit().putStringSet("posted:$email", retained).apply()
        }
    }

    companion object {
        const val EXTRA_OPEN_INBOX = "open_approval_inbox"
        private const val CHANNEL = "report_approvals"
        private const val NOTIFICATION_ID = 1001
        private val refreshLock = Any()
        private val stateLock = Any()
    }
}
