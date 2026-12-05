package com.example.controlluzjarbis

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.controlluzjarbis.datos.BaseDatos
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Muestra los últimos 20 registros guardados en Room. */
class HistorialActivity : AppCompatActivity() {

    private lateinit var tvHistorial: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_historial)

        tvHistorial = findViewById(R.id.tvHistorial)
        findViewById<Button>(R.id.btnActualizar).setOnClickListener { cargar() }
        findViewById<Button>(R.id.btnVolver).setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        cargar()
    }

    private fun cargar() {
        thread(name = "Historial-Thread") {
            val registros = BaseDatos.obtener(this).registroDao().ultimos(20)
            val formato = SimpleDateFormat("dd-MM HH:mm:ss", Locale.getDefault())
            val texto = if (registros.isEmpty()) {
                getString(R.string.historial_vacio)
            } else {
                registros.joinToString("\n") { r ->
                    val nube = if (r.sincronizado) "✓" else "…"
                    "${formato.format(Date(r.timestamp))}  ${r.origen.padEnd(4)}  " +
                        "${r.estado.padEnd(3)}  LDR=${r.adc}  seq=${r.seq}  $nube"
                }
            }
            runOnUiThread { tvHistorial.text = texto }
        }
    }
}
