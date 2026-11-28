package com.example.georeport.ui.auth

import android.content.Intent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import com.example.georeport.data.ServerException
import android.os.Bundle
import com.example.georeport.ui.common.showFeedback
import androidx.appcompat.app.AppCompatActivity
import com.example.georeport.ui.common.fitScreenContent
import com.example.georeport.R
import com.example.georeport.data.AuthValidator
import com.example.georeport.data.UserStore
import com.example.georeport.databinding.ActivityRegisterBinding
import com.example.georeport.ui.common.FeedbackTone
import com.example.georeport.ui.common.connectionFeedback
import com.example.georeport.ui.common.profileValidationFeedback

class RegisterActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRegisterBinding
    private lateinit var userStore: UserStore

    /** Inicializa el formulario de registro y prepara sus acciones. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRegisterBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // El registro se confirma en PostgreSQL mediante la API.
        userStore = UserStore(this)
        fitScreenContent(binding.root)
        setupListeners()
    }

    // Volver cierra esta pantalla; Registrarse inicia la validación del formulario.
    private fun setupListeners() {
        binding.btnBack.setOnClickListener { finish() }
        binding.tvGoToLogin.setOnClickListener { finish() }

        binding.btnRegister.setOnClickListener {
            attemptRegister()
        }
    }

    // Recoge los datos. La contraseña conserva sus espacios tal como el usuario la escribió.
    private fun attemptRegister() {
        val fullName = binding.etFullName.text?.toString()?.trim().orEmpty()
        val email = binding.etRegisterEmail.text?.toString()?.trim().orEmpty()
        val phone = binding.etPhone.text?.toString()?.trim().orEmpty()
        val password = binding.etRegisterPassword.text?.toString().orEmpty()
        val confirmPassword = binding.etConfirmPassword.text?.toString().orEmpty()

        clearErrors()

        // Se muestra el primer error: campos, formatos, confirmación o correo duplicado.
        when {
            fullName.isEmpty() -> {
                binding.tilFullName.error = getString(R.string.msg_name_required)
                binding.etFullName.requestFocus()
            }
            email.isEmpty() -> {
                binding.tilRegisterEmail.error = getString(R.string.msg_field_required)
                binding.etRegisterEmail.requestFocus()
            }
            !AuthValidator.isValidEmail(email) -> {
                binding.tilRegisterEmail.error = getString(R.string.msg_email_invalid)
                binding.etRegisterEmail.requestFocus()
            }
            phone.isEmpty() -> {
                binding.tilPhone.error = getString(R.string.msg_field_required)
                binding.etPhone.requestFocus()
            }
            !AuthValidator.isValidPhone(phone) -> {
                binding.tilPhone.error = getString(R.string.msg_phone_invalid)
                binding.etPhone.requestFocus()
            }
            password.isEmpty() -> {
                binding.tilRegisterPassword.error = getString(R.string.msg_field_required)
                binding.etRegisterPassword.requestFocus()
            }
            !AuthValidator.isValidPassword(password) -> {
                binding.tilRegisterPassword.error = getString(R.string.msg_password_too_short)
                binding.etRegisterPassword.requestFocus()
            }
            confirmPassword.isEmpty() -> {
                binding.tilConfirmPassword.error = getString(R.string.msg_field_required)
                binding.etConfirmPassword.requestFocus()
            }
            password != confirmPassword -> {
                binding.tilConfirmPassword.error = getString(R.string.msg_password_mismatch)
                binding.etConfirmPassword.requestFocus()
            }
            else -> {
                binding.btnRegister.isEnabled = false
                binding.btnBack.isEnabled = false
                binding.tvGoToLogin.isEnabled = false
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { userStore.registerServer(fullName, email, phone, password) }
                        binding.etRegisterPassword.text?.clear()
                        binding.etConfirmPassword.text?.clear()
                        setResult(RESULT_OK, Intent().putExtra(EXTRA_EMAIL, email.trim().lowercase()))
                        finish()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is ServerException && e.status == 409) {
                            binding.tilRegisterEmail.error = getString(R.string.msg_email_registered) + ". Inicia sesión."
                            binding.etRegisterEmail.requestFocus()
                        } else {
                            binding.root.showFeedback(registrationFeedback(e), FeedbackTone.ERROR)
                        }
                    } finally {
                        binding.btnRegister.isEnabled = true
                        binding.btnBack.isEnabled = true
                        binding.tvGoToLogin.isEnabled = true
                    }
                }
            }
        }
    }

    /** Traduce errores de registro o conexión en indicaciones para corregir el formulario. */
    private fun registrationFeedback(error: Exception): String {
        if (error is ServerException && error.status == 400) {
            return error.profileValidationFeedback() ?: when (error.message) {
                "Correo inválido" -> getString(R.string.msg_email_invalid)
                "La contraseña debe tener entre 6 y 1024 caracteres" -> "La contraseña debe tener entre 6 y 1024 caracteres."
                else -> "Revisa los datos del formulario e inténtalo de nuevo."
            }
        }
        return error.connectionFeedback(getString(R.string.msg_register_save_error))
    }

    // Quita los mensajes anteriores antes de revisar de nuevo el formulario.
    private fun clearErrors() {
        binding.tilFullName.error = null
        binding.tilRegisterEmail.error = null
        binding.tilPhone.error = null
        binding.tilRegisterPassword.error = null
        binding.tilConfirmPassword.error = null
    }

    companion object {
        const val EXTRA_EMAIL = "EXTRA_EMAIL"
    }
}
