package com.example.georeport.ui.common

import android.app.Activity
import android.content.Intent
import com.example.georeport.data.UserStore
import com.example.georeport.data.ModerationClient
import com.example.georeport.domain.Role
import com.example.georeport.ui.auth.LoginActivity
import com.example.georeport.ui.home.HomeActivity
import com.example.georeport.ui.reports.ReportsActivity

object SessionNavigation {
    /** Abre la pantalla que corresponde al rol de la sesión vigente o dirige al inicio de sesión. */
    fun route(activity: Activity) {
        val identity = UserStore(activity).sessionIdentity()
        val target = when(identity?.second) {
            Role.ADMINISTRADOR -> if (ModerationClient.connected(identity.first)) ReportsActivity::class.java else LoginActivity::class.java
            Role.CIUDADANO -> if (ModerationClient.connected(identity.first)) HomeActivity::class.java else LoginActivity::class.java
            null -> LoginActivity::class.java
        }
        activity.startActivity(Intent(activity, target).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("admin", identity?.second == Role.ADMINISTRADOR)
        })
        activity.finish()
    }
    /** Comprueba la sesión y el rol requerido antes de permitir el acceso a una pantalla. */
    fun require(activity: Activity, role: Role? = null): Boolean {
        val identity = UserStore(activity).sessionIdentity()
        if(identity == null || (role != null && identity.second != role) ||
            !ModerationClient.connected(identity.first)) { route(activity); return false }
        return true
    }
    /** Borra la sesión y redirige al usuario al inicio de sesión. */
    fun logout(activity: Activity) { UserStore(activity).clearSession(); route(activity) }
}
