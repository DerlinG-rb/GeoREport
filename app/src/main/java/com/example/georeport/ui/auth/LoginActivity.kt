package com.example.georeport.ui.auth

import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.georeport.ui.common.fitScreenContent
import com.example.georeport.R
import com.example.georeport.data.AuthValidator
import com.example.georeport.data.ServerException
import com.example.georeport.data.UserStore
import com.example.georeport.databinding.ActivityLoginBinding
import com.example.georeport.databinding.DialogPasswordRecoveryBinding
import com.example.georeport.databinding.DialogPasswordResetCodeBinding
import com.example.georeport.ui.common.FeedbackTone
import com.example.georeport.ui.common.connectionFeedback
import com.example.georeport.ui.common.geoAlertDialog
import com.example.georeport.ui.common.showFeedback
import com.example.georeport.ui.common.showFeedbackDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import com.example.georeport.data.ModerationClient

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private lateinit var userStore: UserStore

    private val registerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            result.data?.getStringExtra(RegisterActivity.EXTRA_EMAIL)?.let { email ->
                binding.etEmail.setText(email)
                binding.etPassword.text?.clear()
                binding.etPassword.requestFocus()
            }
            showFeedbackDialog(
                FeedbackTone.SUCCESS,
                getText(R.string.msg_register_success_title),
                getText(R.string.msg_register_success)
            )
        }
    }

    /** Prepara la pantalla de acceso, recupera una sesión vigente y abre el registro cuando se solicita. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        userStore = UserStore(this)
        userStore.sessionIdentity()?.let { (email, _) ->
            if (ModerationClient.connected(email)) {
                com.example.georeport.ui.common.SessionNavigation.route(this)
                return
            }
            userStore.clearSession()
        }

        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        fitScreenContent(binding.root)
        setupListeners()
        if (savedInstanceState == null && intent.getBooleanExtra("register", false)) {
            registerLauncher.launch(Intent(this, RegisterActivity::class.java))
        }
    }

    /** Conecta los botones de registro, inicio de sesión y recuperación de contraseña. */
    private fun setupListeners() {
        binding.tvGoToRegister.setOnClickListener {
            registerLauncher.launch(Intent(this, RegisterActivity::class.java))
        }

        binding.btnLogin.setOnClickListener {
            attemptLogin()
        }

        binding.tvForgotPassword.setOnClickListener {
            showPasswordRecovery()
        }
    }

    /** Abre el diálogo para pedir un código por correo o usar uno recibido. */
    private fun showPasswordRecovery() {
        val recovery = DialogPasswordRecoveryBinding.inflate(layoutInflater)
        recovery.recoveryEmail.setText(binding.etEmail.text?.toString()?.trim().orEmpty())
        val dialog = geoAlertDialog()
            .setTitle(R.string.password_recovery_title)
            .setView(recovery.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.password_recovery_have_code, null)
            .setPositiveButton(R.string.password_recovery_send, null)
            .create()
        dialog.setOnShowListener {
            val send = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
            val cancel = dialog.getButton(DialogInterface.BUTTON_NEGATIVE)
            val haveCode = dialog.getButton(DialogInterface.BUTTON_NEUTRAL)
            /** Valida el correo del diálogo y muestra el error junto al campo si es necesario. */
            fun recoveryEmail(): String? {
                val email = recovery.recoveryEmail.text?.toString()?.trim().orEmpty()
                if (!AuthValidator.isValidEmail(email)) {
                    recovery.recoveryEmailLayout.error = getString(R.string.msg_email_invalid)
                    return null
                }
                recovery.recoveryEmailLayout.error = null
                return email
            }
            haveCode.setOnClickListener {
                val email = recoveryEmail() ?: return@setOnClickListener
                dialog.dismiss()
                showPasswordResetCode(email, requested = false)
            }
            send.setOnClickListener {
                val email = recoveryEmail() ?: return@setOnClickListener
                send.isEnabled = false
                cancel.isEnabled = false
                haveCode.isEnabled = false
                recovery.recoveryEmail.isEnabled = false
                dialog.setCancelable(false)
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { ModerationClient.requestPasswordReset(email) }
                        dialog.dismiss()
                        showPasswordResetCode(email, requested = true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        recovery.recoveryEmailLayout.error = when ((e as? ServerException)?.status) {
                            400 -> getString(R.string.msg_email_invalid)
                            503 -> getString(R.string.password_recovery_unavailable)
                            else -> e.connectionFeedback(getString(R.string.password_recovery_error))
                        }
                    } finally {
                        send.isEnabled = true
                        cancel.isEnabled = true
                        haveCode.isEnabled = true
                        recovery.recoveryEmail.isEnabled = true
                        dialog.setCancelable(true)
                    }
                }
            }
        }
        recovery.recoveryEmail.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
    }

    /** Recibe el código y la contraseña nueva, valida la confirmación y envía el cambio al servidor. */
    private fun showPasswordResetCode(email: String, requested: Boolean) {
        val form = DialogPasswordResetCodeBinding.inflate(layoutInflater)
        form.resetInstructions.text = getString(
            if (requested) R.string.password_recovery_requested else R.string.password_recovery_enter, email
        )
        val dialog = geoAlertDialog()
            .setTitle(R.string.password_recovery_title)
            .setView(form.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.password_recovery_save, null)
            .create()
        dialog.setOnShowListener {
            val save = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
            val cancel = dialog.getButton(DialogInterface.BUTTON_NEGATIVE)
            save.setOnClickListener {
                val code = form.resetCode.text?.toString()?.trim().orEmpty()
                val password = form.resetNewPassword.text?.toString().orEmpty()
                val confirmation = form.resetConfirmation.text?.toString().orEmpty()
                form.resetCodeLayout.error = null
                form.resetNewPasswordLayout.error = null
                form.resetConfirmationLayout.error = null
                when {
                    code.length != 8 || code.any { it !in '0'..'9' } -> {
                        form.resetCodeLayout.error = getString(R.string.password_recovery_code_format)
                        form.resetCode.requestFocus()
                        return@setOnClickListener
                    }
                    !AuthValidator.isValidPassword(password) -> {
                        form.resetNewPasswordLayout.error = getString(R.string.msg_password_too_short)
                        form.resetNewPassword.requestFocus()
                        return@setOnClickListener
                    }
                    password != confirmation -> {
                        form.resetConfirmationLayout.error = getString(R.string.msg_password_mismatch)
                        form.resetConfirmation.requestFocus()
                        return@setOnClickListener
                    }
                }

                val fields = listOf(form.resetCode, form.resetNewPassword, form.resetConfirmation)
                fields.forEach { it.isEnabled = false }
                save.isEnabled = false
                cancel.isEnabled = false
                dialog.setCancelable(false)
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { ModerationClient.resetPassword(email, code, password) }
                        dialog.dismiss()
                        binding.etEmail.setText(email)
                        binding.etPassword.text?.clear()
                        showFeedbackDialog(FeedbackTone.SUCCESS, getText(R.string.password_recovery_success_title),
                            getText(R.string.password_recovery_success))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        form.resetCodeLayout.error = when ((e as? ServerException)?.status) {
                            400 -> e.message ?: getString(R.string.password_recovery_save_error)
                            503 -> getString(R.string.password_recovery_unavailable)
                            else -> e.connectionFeedback(getString(R.string.password_recovery_save_error))
                        }
                    } finally {
                        fields.forEach { it.isEnabled = true }
                        save.isEnabled = true
                        cancel.isEnabled = true
                        dialog.setCancelable(true)
                    }
                }
            }
        }
        form.resetCode.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
    }

    /** Valida las credenciales, inicia la sesión en el servidor y abre la pantalla del rol correspondiente. */
    private fun attemptLogin() {
        val email = binding.etEmail.text?.toString()?.trim().orEmpty()
        val password = binding.etPassword.text?.toString().orEmpty()

        binding.tilEmail.error = null
        binding.tilPassword.error = null

        when {
            email.isEmpty() -> {
                binding.tilEmail.error = getString(R.string.msg_field_required)
                binding.etEmail.requestFocus()
            }
            !AuthValidator.isValidEmail(email) -> {
                binding.tilEmail.error = getString(R.string.msg_email_invalid)
                binding.etEmail.requestFocus()
            }
            password.isEmpty() -> {
                binding.tilPassword.error = getString(R.string.msg_field_required)
                binding.etPassword.requestFocus()
            }
            else -> {
                binding.btnLogin.isEnabled = false
                binding.tvGoToRegister.isEnabled = false
                binding.tvForgotPassword.isEnabled = false
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { userStore.loginServer(email, password) }
                        binding.etPassword.text?.clear()
                        com.example.georeport.ui.common.SessionNavigation.route(this@LoginActivity)
                    } catch (e: CancellationException) {
                        userStore.clearSession()
                        throw e
                    } catch (e: Exception) {
                        userStore.clearSession()
                        val message = when ((e as? ServerException)?.status) {
                            401 -> getString(R.string.msg_login_incorrect_credentials)
                            400 -> "Revisa el correo y la contraseña."
                            else -> when (e.message) {
                                "No se pudo guardar el perfil en el dispositivo", "No se pudo guardar la sesión" ->
                                    "No se pudo guardar la sesión en este dispositivo. Inténtalo de nuevo."
                                else -> e.connectionFeedback("No se pudo iniciar sesión. Inténtalo de nuevo.")
                            }
                        }
                        binding.root.showFeedback(message, FeedbackTone.ERROR)
                    } finally {
                        binding.btnLogin.isEnabled = true
                        binding.tvGoToRegister.isEnabled = true
                        binding.tvForgotPassword.isEnabled = true
                    }
                }
            }
        }
    }


}
