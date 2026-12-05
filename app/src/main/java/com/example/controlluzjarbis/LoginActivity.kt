package com.example.controlluzjarbis

import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class LoginActivity : AppCompatActivity() {

    private lateinit var tvModo: TextView
    private lateinit var etUsuario: EditText
    private lateinit var etContrasena: EditText
    private lateinit var btnAccion: Button
    private lateinit var tvError: TextView

    private var modoRegistro = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        tvModo = findViewById(R.id.tvModo)
        etUsuario = findViewById(R.id.etUsuario)
        etContrasena = findViewById(R.id.etContrasena)
        btnAccion = findViewById(R.id.btnAccion)
        tvError = findViewById(R.id.tvError)

        modoRegistro = !Credenciales.hayUsuario(this)
        if (modoRegistro) {
            tvModo.text = getString(R.string.login_modo_registro)
            btnAccion.text = getString(R.string.login_registrar)
        } else {
            tvModo.text = getString(R.string.login_modo_ingreso)
            btnAccion.text = getString(R.string.login_ingresar)
        }

        btnAccion.setOnClickListener { enviar() }
    }

    private fun enviar() {
        val usuario = etUsuario.text.toString().trim()
        val contrasena = CharArray(etContrasena.length()).also {
            TextUtils.getChars(etContrasena.text, 0, etContrasena.length(), it, 0)
        }

        if (usuario.isEmpty() || contrasena.isEmpty()) {
            mostrarError(getString(R.string.login_error_vacio))
            return
        }
        if (modoRegistro && contrasena.size < 4) {
            mostrarError(getString(R.string.login_error_corta))
            return
        }

        tvError.text = ""
        btnAccion.isEnabled = false

        // PBKDF2 tarda a propósito: se calcula fuera del hilo principal
        thread(name = "Login-Thread") {
            val ok = if (modoRegistro) {
                Credenciales.registrar(this, usuario, contrasena)
                true
            } else {
                Credenciales.verificar(this, usuario, contrasena)
            }
            contrasena.fill('\u0000')

            runOnUiThread {
                btnAccion.isEnabled = true
                if (ok) {
                    etContrasena.text.clear()
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                } else {
                    mostrarError(getString(R.string.login_error_credenciales))
                }
            }
        }
    }

    private fun mostrarError(mensaje: String) {
        tvError.text = mensaje
    }
}
