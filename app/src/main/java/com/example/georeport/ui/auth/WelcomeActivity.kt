package com.example.georeport.ui.auth

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import com.example.georeport.R
import com.example.georeport.data.ModerationClient
import com.example.georeport.data.UserStore
import com.example.georeport.ui.common.*
import com.google.android.material.button.MaterialButton

class WelcomeActivity : AppCompatActivity() {
    /** Reanuda una sesión vigente o muestra los accesos para registrarse e iniciar sesión. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (UserStore(this).sessionIdentity()?.first?.let(ModerationClient::connected) == true) {
            SessionNavigation.route(this)
            return
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }
        val root = ScrollView(this).apply { isFillViewport = true; addView(content) }
        setContentView(root)
        fitScreenContent(root)
        content.addView(ImageView(this).apply {
            setImageResource(R.drawable.geo_brand)
            adjustViewBounds = true
            contentDescription = getString(R.string.app_name)
        }, LinearLayout.LayoutParams(-1, -2))
        content.addView(designText("Tu comunidad, mejor conectada").apply { gravity = Gravity.CENTER })
        content.addView(ImageView(this).apply {
            setImageResource(R.drawable.welcome_illustration)
            adjustViewBounds = true
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24); bottomMargin = dp(24) })
        content.addView(MaterialButton(this).apply {
            text = "Comenzar"
            setOnClickListener { startActivity(Intent(context, LoginActivity::class.java).putExtra("register", true)) }
        }, LinearLayout.LayoutParams(-1, -2))
        content.addView(MaterialButton(this).apply {
            text = "Ya tengo una cuenta"
            applyGeoSecondaryButton()
            setOnClickListener { startActivity(Intent(context, LoginActivity::class.java)) }
        }, LinearLayout.LayoutParams(-1, -2))
    }
}
