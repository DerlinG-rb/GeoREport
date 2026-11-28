package com.example.georeport.data

import android.util.Patterns

object AuthValidator {

    const val MIN_PASSWORD_LENGTH = 6
    const val MIN_PHONE_DIGITS = 7

    /** Valida el formato del correo después de retirar espacios de los extremos. */
    fun isValidEmail(email: String): Boolean =
        Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()

    /** Comprueba que la contraseña alcance la longitud mínima requerida. */
    fun isValidPassword(password: String): Boolean =
        password.length >= MIN_PASSWORD_LENGTH

    /** Valida el celular contando sus dígitos, aunque el texto incluya separadores. */
    fun isValidPhone(phone: String): Boolean =
        phone.count { it.isDigit() } >= MIN_PHONE_DIGITS
}
