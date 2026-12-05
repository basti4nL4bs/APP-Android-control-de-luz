package com.example.controlluzjarbis

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Usuario local de la app. La contraseña nunca se guarda: se guarda el hash
 * PBKDF2WithHmacSHA256 con una sal aleatoria. Llamar fuera del hilo principal
 * (derivar la clave tarda un poco a propósito).
 */
object Credenciales {

    private const val PREFS = "credenciales"
    private const val ALGORITMO = "PBKDF2WithHmacSHA256"
    private const val ITERACIONES = 120_000
    private const val LARGO_BITS = 256
    private const val LARGO_SAL = 16

    fun hayUsuario(context: Context): Boolean =
        prefs(context).contains("hash")

    fun registrar(context: Context, usuario: String, contrasena: CharArray) {
        val sal = ByteArray(LARGO_SAL).also { SecureRandom().nextBytes(it) }
        val hash = derivar(contrasena, sal, ITERACIONES)
        prefs(context).edit()
            .putString("usuario", usuario)
            .putString("sal", codificar(sal))
            .putString("hash", codificar(hash))
            .putInt("iteraciones", ITERACIONES)
            .commit()
    }

    fun verificar(context: Context, usuario: String, contrasena: CharArray): Boolean {
        val p = prefs(context)
        val usuarioGuardado = p.getString("usuario", null) ?: return false
        val sal = p.getString("sal", null)?.let { decodificar(it) } ?: return false
        val hashGuardado = p.getString("hash", null)?.let { decodificar(it) } ?: return false
        val iteraciones = p.getInt("iteraciones", ITERACIONES)

        val hash = derivar(contrasena, sal, iteraciones)
        // Comparación en tiempo constante
        return MessageDigest.isEqual(hash, hashGuardado) && usuario == usuarioGuardado
    }

    private fun derivar(contrasena: CharArray, sal: ByteArray, iteraciones: Int): ByteArray {
        val spec = PBEKeySpec(contrasena, sal, iteraciones, LARGO_BITS)
        try {
            return SecretKeyFactory.getInstance(ALGORITMO).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun codificar(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decodificar(texto: String) = Base64.decode(texto, Base64.NO_WRAP)
}
