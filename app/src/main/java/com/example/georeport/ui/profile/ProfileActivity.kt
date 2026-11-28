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
import androidx.activity.addCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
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
    private var editing = false

    /** Prepara la pantalla de cuenta para consultar o editar el perfil de la sesión actual. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!SessionNavigation.require(this)) return
        val users = UserStore(this)
        val email = users.getSessionEmail().orEmpty()
        val admin = users.sessionIdentity()?.second == Role.ADMINISTRADOR
        val binding = ActivityProfileBinding.inflate(layoutInflater)
        editing = savedInstanceState?.getBoolean(STATE_EDITING) == true
        var saving = false
        setContentView(binding.root)
        val brand = brandRow().apply {
            if (admin) importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        binding.root.addView(brand, 0)
        binding.toolbarProfile.title = if (admin) "Cuenta" else "Mi cuenta"
        val avatar = designText("", 20f).apply {
            if (admin) importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            gravity = Gravity.CENTER
            minimumHeight = dp(54)
            background = roundedSurface(R.color.primary_light, 100)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val headerName = designText("", 20f).apply { setPadding(0, 0, 0, dp(4)) }
        /** Actualiza el nombre del perfil y las iniciales del encabezado. */
        fun updateHeader(name: String) {
            val label = name.ifBlank { if (admin) "Administrador" else "Ciudadano" }
            headerName.text = label
            avatar.text = label.trim().split(Regex("""\s+""")).take(2)
                .mapNotNull { it.firstOrNull() }.joinToString("").uppercase()
        }

        binding.profileContent.addView(designPanel {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(avatar, LinearLayout.LayoutParams(dp(54), -2))
            addView(LinearLayout(this@ProfileActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(headerName)
                addView(designText(if (admin) "Administrador" else "Ciudadano", 14f).apply {
                    applyStatusPill(R.color.primary_light, R.color.primary_dark)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        }, 0)
        val editableFields = listOf(binding.etProfileName, binding.etProfilePhone)
            .map { field -> field to field.keyListener }
        binding.etProfileEmail.setText(email)
        binding.etProfileEmail.keyListener = null

        /** Rellena los campos con el nombre y celular guardados. */
        fun showSavedProfile() {
            val name = users.getUserName(email).orEmpty()
            updateHeader(name)
            binding.etProfileName.setText(name)
            binding.etProfilePhone.setText(users.getSessionPhone())
        }

        /** Ajusta los campos y botones según el modo de edición o guardado. */
        fun showEditState() {
            val canEdit = editing && !saving
            for ((field, listener) in editableFields) {
                if (!canEdit) field.clearFocus()
                field.keyListener = if (canEdit) listener else null
                field.isFocusable = canEdit
                field.isFocusableInTouchMode = canEdit
                field.isClickable = canEdit
                field.isLongClickable = canEdit
                field.isCursorVisible = canEdit
            }
            binding.profileDescription.setText(if (editing) R.string.profile_description else R.string.profile_view_description)
            binding.btnSaveProfile.setText(if (editing) R.string.profile_save else R.string.profile_edit)
            binding.btnSaveProfile.setIconResource(if (editing) R.drawable.ic_check_circle else R.drawable.ic_person)
            binding.btnSaveProfile.isEnabled = !saving
            binding.btnCancelProfile.isVisible = editing
            binding.btnCancelProfile.isEnabled = !saving
            binding.btnProfileLogout.isEnabled = !saving
        }

        /** Cierra el teclado, termina la edición y restaura los datos guardados. */
        fun finishEditing() {
            WindowCompat.getInsetsController(window, binding.root).hide(WindowInsetsCompat.Type.ime())
            editing = false
            binding.tilProfileName.error = null
            binding.tilProfilePhone.error = null
            showSavedProfile()
            showEditState()
        }

        /** Solicita confirmación si el administrador va a salir con cambios de perfil sin guardar. */
        fun withSavedChanges(action: () -> Unit) {
            val changed = binding.etProfileName.text?.toString().orEmpty() != users.getUserName(email).orEmpty() ||
                binding.etProfilePhone.text?.toString().orEmpty() != users.getSessionPhone()
            if (admin && editing && changed) {
                geoAlertDialog(FeedbackTone.WARNING)
                    .setTitle("¿Descartar cambios del perfil?")
                    .setMessage("Los cambios en el nombre o el teléfono todavía no se han guardado.")
                    .setNegativeButton("Seguir editando", null)
                    .setPositiveButton("Descartar cambios") { _, _ -> action() }
                    .show()
            } else action()
        }

        val navigation = reportNavigation(admin, 3) { tab ->
            if (saving) return@reportNavigation
            withSavedChanges {
                if (tab == 1 && !admin) SessionNavigation.route(this)
                else if (admin && intent.getIntExtra("adminDestination", 0) == tab) finish()
                else {
                    startActivity(Intent(this, ReportsActivity::class.java).apply {
                        putExtra("admin", admin)
                        if (admin) putExtra("adminDestination", tab)
                    })
                    finish()
                }
            }
        }
        binding.root.addView(navigation)
        fitScreenContent(binding.root) { window ->
            brand.visibility = if (window.heightDp < 440) android.view.View.GONE else android.view.View.VISIBLE
            navigation.visibility = if (window.keyboardVisible) android.view.View.GONE else android.view.View.VISIBLE
        }
        showSavedProfile()
        showEditState()
        onBackPressedDispatcher.addCallback(this) {
            if (!saving) withSavedChanges {
                if (editing) finishEditing() else finish()
            }
        }
        binding.toolbarProfile.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.btnCancelProfile.setOnClickListener { withSavedChanges { finishEditing() } }
        binding.btnSaveProfile.setOnClickListener {
            if (!editing) {
                editing = true
                showEditState()
                if (binding.etProfileName.requestFocus()) {
                    WindowCompat.getInsetsController(window, binding.root).show(WindowInsetsCompat.Type.ime())
                }
                return@setOnClickListener
            }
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
                    saving = true
                    showEditState()
                    lifecycleScope.launch {
                        try {
                            val saved = withContext(Dispatchers.IO) { users.updateProfile(name, phone) }
                            if (saved) finishEditing()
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
                            saving = false
                            showEditState()
                        }
                    }
                }
            }
        }
        binding.btnProfileLogout.setOnClickListener {
            withSavedChanges {
                geoAlertDialog(FeedbackTone.WARNING).setTitle("Cerrar sesión")
                    .setMessage("¿Deseas cerrar tu sesión?")
                    .setPositiveButton("Cerrar sesión") { _, _ -> SessionNavigation.logout(this) }
                    .setNegativeButton("Cancelar", null).show()
            }
        }
    }

    /** Guarda si la pantalla estaba en modo de edición antes de recrearse. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_EDITING, editing)
    }

    private companion object {
        const val STATE_EDITING = "profile.editing"
    }
}
