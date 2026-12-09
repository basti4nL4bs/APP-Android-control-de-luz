package com.example.controlluzjarbis

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class LoginActivity : AppCompatActivity() {

    private lateinit var baseDatos: BaseDatosJarbis
    private lateinit var etUsuario: EditText
    private lateinit var etClave: EditText
    private lateinit var btnIniciarSesion: Button
    private lateinit var btnRegistrarUsuario: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        baseDatos = BaseDatosJarbis(this)

        etUsuario = findViewById(R.id.etUsuario)
        etClave = findViewById(R.id.etClave)
        btnIniciarSesion = findViewById(R.id.btnIniciarSesion)
        btnRegistrarUsuario = findViewById(R.id.btnRegistrarUsuario)

        btnIniciarSesion.setOnClickListener {
            val usuario = etUsuario.text.toString().trim()
            val clave = etClave.text.toString()

            if (usuario.isEmpty() || clave.isEmpty()) {
                Toast.makeText(this, "Ingresa usuario y contraseña", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            if (baseDatos.validarCredenciales(usuario, clave)) {
                Toast.makeText(this, "Bienvenido, $usuario", Toast.LENGTH_SHORT).show()
                val intent = Intent(this, MainActivity::class.java).apply {
                    putExtra("USUARIO_ACTIVO", usuario)
                }
                startActivity(intent)
                finish()
            } else {
                Toast.makeText(this, "Credenciales incorrectas", Toast.LENGTH_SHORT).show()
            }
        }

        btnRegistrarUsuario.setOnClickListener {
            val usuario = etUsuario.text.toString().trim()
            val clave = etClave.text.toString()

            if (usuario.length < 3 || clave.length < 4) {
                Toast.makeText(
                    this,
                    "Usuario mín. 3 caracteres y contraseña mín. 4",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }

            val creado = baseDatos.registrarUsuario(usuario, clave)
            if (creado) {
                Toast.makeText(this, "Usuario '$usuario' registrado. Ahora inicia sesión.", Toast.LENGTH_LONG).show()
                etClave.text.clear()
            } else {
                Toast.makeText(this, "Ese usuario ya existe", Toast.LENGTH_SHORT).show()
            }
        }
    }
}