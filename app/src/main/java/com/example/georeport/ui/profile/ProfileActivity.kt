package com.example.georeport.ui.profile

import android.os.Bundle
import android.content.Intent
import com.example.georeport.domain.Role
import com.example.georeport.ui.common.brandRow
import com.example.georeport.ui.common.designPanel
import com.example.georeport.ui.common.designText
import com.example.georeport.ui.common.reportNavigation
import com.example.georeport.ui.common.applyStatusPill
import com.example.georeport.ui.common.roundedSurface
import com.example.georeport.ui.common.dp
import com.example.georeport.R
import android.view.Gravity
import android.widget.LinearLayout
import com.example.georeport.ui.reports.ReportsActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import androidx.appcompat.app.AppCompatActivity
import com.example.georeport.data.AuthValidator
import com.example.georeport.data.ServerException
import com.example.georeport.data.UserStore
import com.example.georeport.databinding.ActivityProfileBinding
import com.example.georeport.ui.common.FeedbackTone
import com.example.georeport.ui.common.SessionNavigation
import com.example.georeport.ui.common.connectionFeedback
import com.example.georeport.ui.common.fitScreenContent
import com.example.georeport.ui.common.geoAlertDialog
import com.example.georeport.ui.common.profileValidationFeedback
import com.example.georeport.ui.common.sessionFeedback
import com.example.georeport.ui.common.showFeedback

class ProfileActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!SessionNavigation.require(this)) return
        val users = UserStore(this)
        val email = users.getSessionEmail().orEmpty()
        val admin = users.sessionIdentity()?.second == Role.ADMINISTRADOR
        val binding = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)
        val brand = brandRow()
        binding.root.addView(brand, 0)
        binding.toolbarProfile.title = if (admin) "Cuenta" else "Mi cuenta"
        binding.profileContent.addView(designPanel {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val name = users.getUserName(email) ?: if (admin) "Administrador" else "Ciudadano"
            val initials = name.trim().split(Regex("""\s+""")).take(2).mapNotNull { it.firstOrNull() }
                .joinToString("").uppercase()
            addView(designText(initials, 20f).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(54)
                background = roundedSurface(R.color.primary_light, 100)
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(54), -2))
            addView(LinearLayout(this@ProfileActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(designText(name, 20f).apply { setPadding(0, 0, 0, dp(4)) })
                addView(designText(if (admin) "Administrador" else "Ciudadano", 14f).apply {
                    applyStatusPill(R.color.primary_light, R.color.primary_dark)
                })
                if (admin) addView(designText(email, 14f))
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        }, 0)
        val navigation = reportNavigation(admin, 3) { tab ->
            if (tab == 1 && !admin) SessionNavigation.route(this)
            else {
                startActivity(Intent(this, ReportsActivity::class.java).apply {
                    putExtra("admin", admin)
                    putExtra("deliveries", admin && tab == 2)
                })
                finish()
            }
        }
        binding.root.addView(navigation)
        fitScreenContent(binding.root) { window ->
            brand.visibility = if (window.heightDp < 440) android.view.View.GONE else android.view.View.VISIBLE
            navigation.visibility = if (window.keyboardVisible) android.view.View.GONE else android.view.View.VISIBLE
        }
        binding.toolbarProfile.setNavigationOnClickListener { finish() }
        if (savedInstanceState == null) {
            binding.etProfileName.setText(users.getUserName(email).orEmpty())
            binding.etProfilePhone.setText(users.getSessionPhone())
        }
        binding.etProfileEmail.setText(email)
        binding.etProfileEmail.keyListener = null
        binding.btnSaveProfile.setOnClickListener {
            val name = binding.etProfileName.text.toString().trim()
            val phone = binding.etProfilePhone.text.toString().trim()
            binding.tilProfileName.error = null
            binding.tilProfilePhone.error = null
            when {
                name.isBlank() -> {
                    binding.tilProfileName.error = "Escribe tu nombre"
                    binding.etProfileName.requestFocus()
                }
                !AuthValidator.isValidPhone(phone) -> {
                    binding.tilProfilePhone.error = "Ingresa un celular válido (mínimo 7 dígitos)"
                    binding.etProfilePhone.requestFocus()
                }
                else -> {
                    binding.btnSaveProfile.isEnabled = false
                    lifecycleScope.launch {
                        try {
                            val saved = withContext(Dispatchers.IO) { users.updateProfile(name, phone) }
                            binding.root.showFeedback(
                                if (saved) "Perfil actualizado" else "No se pudo guardar el perfil.",
                                if (saved) FeedbackTone.SUCCESS else FeedbackTone.ERROR,
                                navigation
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            val message = e.sessionFeedback() ?: if (e is ServerException && e.status == 400) {
                                e.profileValidationFeedback() ?: "Revisa el nombre y el teléfono."
                            } else e.connectionFeedback("No se pudo guardar el perfil. Inténtalo de nuevo.")
                            binding.root.showFeedback(message, FeedbackTone.ERROR, navigation)
                        } finally {
                            binding.btnSaveProfile.isEnabled = true
                        }
                    }
                }
            }
        }
        binding.btnProfileLogout.setOnClickListener {
            geoAlertDialog(FeedbackTone.WARNING).setTitle("Cerrar sesión")
                .setMessage("¿Deseas cerrar tu sesión?")
                .setPositiveButton("Cerrar sesión") { _, _ -> SessionNavigation.logout(this) }
                .setNegativeButton("Cancelar", null).show()
        }
    }
}
