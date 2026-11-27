package com.example.georeport.ui.auth

import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.georeport.ui.common.fitScreenContent
import com.example.georeport.R
import com.example.georeport.data.AuthValidator
import com.example.georeport.data.ServerException
import com.example.georeport.data.UserStore
import com.example.georeport.databinding.ActivityLoginBinding
import com.example.georeport.ui.common.FeedbackTone
import com.example.georeport.ui.common.connectionFeedback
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

    private fun setupListeners() {
        binding.tvGoToRegister.setOnClickListener {
            registerLauncher.launch(Intent(this, RegisterActivity::class.java))
        }

        binding.btnLogin.setOnClickListener {
            attemptLogin()
        }

        binding.tvForgotPassword.setOnClickListener {
            binding.root.showFeedback(R.string.msg_forgot_password_info, FeedbackTone.INFO)
        }
    }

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
                    }
                }
            }
        }
    }


}
