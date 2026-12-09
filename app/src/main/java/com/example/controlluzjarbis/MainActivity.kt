package com.example.controlluzjarbis

import com.example.controlluzjarbis.BuildConfig
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.method.ScrollingMovementMethod
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var baseDatos: BaseDatosJarbis
    private val gestorSecuencia = GestorSecuencia()
    private var ultimoSeqEnviado: Int? = null
    private var usuarioActivo: String = "usuario"

    private lateinit var tvEstadoConexion: TextView
    private lateinit var tvEstadoLuz: TextView
    private lateinit var tvLog: TextView
    private lateinit var btnConectar: Button
    private lateinit var btnEncender: Button
    private lateinit var btnApagar: Button
    private lateinit var btnEstado: Button
    private lateinit var btnVoz: Button

    private var bluetoothSocket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null
    private var inputStream: InputStream? = null

    @Volatile
    private var conectado = false

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val NOMBRE_DISPOSITIVO = "LUZACT"
    }

    // Launcher para permisos en tiempo de ejecución
    private val permisosLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { resultados ->
        val denegados = resultados.filterValues { !it }.keys
        if (denegados.isEmpty()) {
            agregarLog("Permisos concedidos correctamente.")
        } else {
            agregarLog("Advertencia: Faltan permisos -> ${denegados.joinToString()}")
            Toast.makeText(this, "Debes aceptar permisos de Bluetooth y Micrófono", Toast.LENGTH_LONG).show()
        }
    }

    // Launcher para activar Bluetooth si está apagado
    private val activarBtLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            agregarLog("Bluetooth activado. Intentando conectar...")
            conectarBluetooth()
        } else {
            agregarLog("El usuario canceló la activación de Bluetooth.")
        }
    }

    // Launcher para captura de voz desde el micrófono del teléfono
    private val vozLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val texto = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim() ?: ""

            if (texto.isNotEmpty()) {
                agregarLog("Voz detectada: \"$texto\"")
                procesarComandoVoz(texto)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        baseDatos = BaseDatosJarbis(this)
        usuarioActivo = intent.getStringExtra("USUARIO_ACTIVO")?.takeIf { it.isNotBlank() } ?: "usuario"

        inicializarVistas()
        configurarEventos()
        agregarLog("Sesión iniciada como: $usuarioActivo (Mantén presionado el estado de luz para ver el historial).")
        verificarYSolicitarPermisos()
    }

    private fun inicializarVistas() {
        tvEstadoConexion = findViewById(R.id.tvEstadoConexion)
        tvEstadoLuz = findViewById(R.id.tvEstadoLuz)
        tvLog = findViewById(R.id.tvLog)
        tvLog.movementMethod = ScrollingMovementMethod()

        btnConectar = findViewById(R.id.btnConectar)
        btnEncender = findViewById(R.id.btnEncender)
        btnApagar = findViewById(R.id.btnApagar)
        btnEstado = findViewById(R.id.btnEstado)
        btnVoz = findViewById(R.id.btnVoz)

        actualizarEstadoUI(false)
    }

    private fun configurarEventos() {
        btnConectar.setOnClickListener {
            if (conectado) {
                desconectarBluetooth("Desconectado por el usuario.")
            } else {
                conectarBluetooth()
            }
        }
        btnEncender.setOnClickListener { enviarTrama("ON") }
        btnApagar.setOnClickListener { enviarTrama("OFF") }
        btnEstado.setOnClickListener { enviarTrama("STAT") }
        btnVoz.setOnClickListener { iniciarReconocimientoVoz() }

        // Mantener presionado el texto del estado de luz abre el historial guardado en SQLite
        tvEstadoLuz.setOnLongClickListener {
            mostrarDialogoHistorial()
            true
        }
    }

    private fun mostrarDialogoHistorial() {
        val registros = baseDatos.obtenerHistorial(limite = 25)
        val contenido = if (registros.isEmpty()) {
            "Aún no hay lecturas guardadas en la base de datos."
        } else {
            registros.joinToString("\n\n") { r ->
                "[${r.fechaHora}] Seq #${r.seq} | Luz: ${r.estadoLuz} | LDR: ${r.valorAdc}"
            }
        }

        AlertDialog.Builder(this)
            .setTitle("Historial de Lámpara y LDR")
            .setMessage(contenido)
            .setPositiveButton("Cerrar", null)
            .setNeutralButton("Limpiar") { _, _ ->
                baseDatos.limpiarHistorial()
                agregarLog("Historial SQLite limpiado.")
                Toast.makeText(this, "Historial eliminado", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun verificarYSolicitarPermisos(): Boolean {
        val requeridos = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            requeridos.add(Manifest.permission.BLUETOOTH_CONNECT)
            requeridos.add(Manifest.permission.BLUETOOTH_SCAN)
        }

        val faltantes = requeridos.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        return if (faltantes.isNotEmpty()) {
            permisosLauncher.launch(faltantes.toTypedArray())
            false
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    private fun conectarBluetooth() {
        if (!verificarYSolicitarPermisos()) return

        val bluetoothManager = getSystemService(BluetoothManager::class.java)
        val adapter: BluetoothAdapter? = bluetoothManager?.adapter

        if (adapter == null) {
            agregarLog("ERROR: Este dispositivo no soporta Bluetooth.")
            return
        }

        if (!adapter.isEnabled) {
            val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            activarBtLauncher.launch(enableBtIntent)
            return
        }

        val dispositivo = adapter.bondedDevices?.find { it.name == NOMBRE_DISPOSITIVO }
        if (dispositivo == null) {
            agregarLog("ERROR: '$NOMBRE_DISPOSITIVO' no está emparejado en Ajustes > Bluetooth.")
            Toast.makeText(this, "Empareja '$NOMBRE_DISPOSITIVO' en Bluetooth primero", Toast.LENGTH_LONG).show()
            return
        }

        btnConectar.isEnabled = false
        agregarLog("Conectando a $NOMBRE_DISPOSITIVO (${dispositivo.address})...")

        thread(name = "BT-Connect-Thread") {
            try {
                if (adapter.isDiscovering) {
                    adapter.cancelDiscovery()
                }

                cerrarRecursosSilencioso()

                val socket = dispositivo.createRfcommSocketToServiceRecord(SPP_UUID)
                socket.connect()

                bluetoothSocket = socket
                outputStream = socket.outputStream
                inputStream = socket.inputStream
                conectado = true

                runOnUiThread {
                    actualizarEstadoUI(true)
                    agregarLog("¡Enlace SPP establecido con $NOMBRE_DISPOSITIVO!")
                    enviarTrama("STAT")
                }

                escucharRespuestas()
            } catch (e: Exception) {
                conectado = false
                cerrarRecursosSilencioso()
                runOnUiThread {
                    tvEstadoConexion.text = getString(R.string.estado_error)
                    actualizarEstadoUI(false)
                    agregarLog("Fallo conexión: ${e.message}")
                }
            }
        }
    }

    private fun desconectarBluetooth(motivo: String) {
        conectado = false
        cerrarRecursosSilencioso()
        runOnUiThread {
            actualizarEstadoUI(false)
            agregarLog(motivo)
        }
    }

    private fun cerrarRecursosSilencioso() {
        try { inputStream?.close() } catch (_: IOException) {}
        try { outputStream?.close() } catch (_: IOException) {}
        try { bluetoothSocket?.close() } catch (_: IOException) {}
        inputStream = null
        outputStream = null
        bluetoothSocket = null
    }

    private fun enviarTrama(verbo: String) {
        val seqActual = gestorSecuencia.siguienteSeq()
        val trama = ProtocoloLuz.construirComando(seqActual, verbo)
        if (trama == null) {
            agregarLog("Comando inválido para protocolo: \"$verbo\"")
            return
        }

        ultimoSeqEnviado = seqActual
        agregarLog("TX -> ${trama.trim()}")

        if (!conectado || outputStream == null) {
            when (verbo.trim().uppercase()) {
                "ON" -> tvEstadoLuz.text = getString(R.string.lampara_encendida_simulado)
                "OFF" -> tvEstadoLuz.text = getString(R.string.lampara_apagada_simulado)
                "STAT" -> agregarLog("Sin enlace físico activo.")
            }
            return
        }

        thread(name = "BT-TX-Thread") {
            try {
                synchronized(this) {
                    outputStream?.write(trama.toByteArray(Charsets.US_ASCII))
                    outputStream?.flush()
                }
            } catch (e: Exception) {
                desconectarBluetooth("Error TX (enlace perdido): ${e.message}")
            }
        }
    }

    private fun escucharRespuestas() {
        val buffer = ByteArray(256)
        val acumulador = StringBuilder()

        while (conectado) {
            try {
                val bytesLeidos = inputStream?.read(buffer) ?: -1
                if (bytesLeidos == -1) {
                    desconectarBluetooth("El dispositivo remoto cerró la conexión.")
                    break
                }

                val fragmento = String(buffer, 0, bytesLeidos, Charsets.US_ASCII)
                acumulador.append(fragmento)

                var indiceSalto = acumulador.indexOf("\n")
                while (indiceSalto != -1) {
                    val linea = acumulador.substring(0, indiceSalto).trim()
                    acumulador.delete(0, indiceSalto + 1)

                    if (linea.isNotEmpty()) {
                        runOnUiThread {
                            agregarLog("RX <- $linea")
                            procesarRespuesta(linea)
                        }
                    }
                    indiceSalto = acumulador.indexOf("\n")
                }
            } catch (e: Exception) {
                if (conectado) {
                    desconectarBluetooth("Conexión interrumpida: ${e.message}")
                }
                break
            }
        }
    }

    private fun procesarRespuesta(trama: String) {
        when (val resultado = ProtocoloLuz.parsearRespuesta(trama)) {
            is RespuestaArduino.Ok -> {
                if (ultimoSeqEnviado != null && resultado.seq != ultimoSeqEnviado) {
                    agregarLog("Aviso: seq de respuesta (${resultado.seq}) distinto al último enviado ($ultimoSeqEnviado)")
                }
                tvEstadoLuz.text = getString(
                    R.string.lampara_estado_info,
                    resultado.estado,
                    resultado.adc.toString()
                )
                baseDatos.guardarLectura(
                    seq = resultado.seq,
                    estadoLuz = resultado.estado,
                    valorAdc = resultado.adc,
                    origen = "ARDUINO"
                )
                agregarLog("BD Guardado -> Seq #${resultado.seq} | Luz: ${resultado.estado} | LDR: ${resultado.adc}")
            }
            is RespuestaArduino.ErrorDispositivo -> {
                val adcInfo = resultado.adc?.toString() ?: "N/A"
                agregarLog("Arduino reportó ERR (LDR=$adcInfo)")
                Toast.makeText(this, "El dispositivo reportó error de trama", Toast.LENGTH_SHORT).show()
            }
            is RespuestaArduino.Invalida -> {
                agregarLog("Trama descartada (${resultado.motivo}): $trama")
            }
        }
    }

    private fun procesarComandoVoz(texto: String) {
        thread(name = "Gemini-Voice-Thread") {
            val accionIA = consultarGeminiIntencion(texto)
            runOnUiThread {
                agregarLog("DEBUG IA -> ${accionIA ?: "null (fallback local)"}")
            }
            val accionFinal = when (accionIA) {
                "ON", "OFF", "STAT", "NONE" -> accionIA
                else -> InterpreteVoz.interpretarRespaldoLocal(texto)
            }

            runOnUiThread {
                when (accionFinal) {
                    "ON", "OFF", "STAT" -> enviarTrama(accionFinal)
                    else -> {
                        agregarLog("Comando no reconocido o negado: \"$texto\"")
                        Toast.makeText(this, "Comando no reconocido: $texto", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun consultarGeminiIntencion(textoUsuario: String): String? {
        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isBlank()) {
            runOnUiThread { agregarLog("ERR IA: BuildConfig.GEMINI_API_KEY está vacía") }
            return null
        }

        return try {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent?key=$apiKey"
            val url = URL(endpoint)
            val conexion = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 9000
                readTimeout = 15000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            val instruccionSistema = """
                Eres un clasificador de intenciones para controlar una lámpara por voz (solo soporta encender, apagar o consultar estado).
    Responde ÚNICAMENTE con una de estas cuatro palabras exactas, sin puntos, sin explicaciones ni texto extra:
    ON (si el usuario quiere encender, prender, iluminar o dar luz)
    OFF (si el usuario quiere apagar, quitar la luz, bajar la luz o dejar a oscuras)
    STAT (si el usuario pregunta el estado de la lámpara o del sensor/luz)
    NONE (si es una negación como "no prendas" o "no apagues", saludo, ruido o frase sin relación)
            """.trimIndent()

            val payload = JSONObject().apply {
                put(
                    "system_instruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", instruccionSistema))
                    )
                )
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", textoUsuario))
                        )
                    )
                )
            }

            OutputStreamWriter(conexion.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = conexion.responseCode
            if (code !in 200..299) {
                val errStream = conexion.errorStream
                val errText = if (errStream != null) {
                    BufferedReader(InputStreamReader(errStream, Charsets.UTF_8)).use { it.readText() }
                } else {
                    ""
                }
                conexion.disconnect()
                runOnUiThread {
                    agregarLog("HTTP $code -> ${errText.take(180)}")
                }
                return null
            }

            val respuestaTexto = BufferedReader(InputStreamReader(conexion.inputStream, Charsets.UTF_8)).use { reader ->
                reader.readText()
            }
            conexion.disconnect()

            val jsonRespuesta = JSONObject(respuestaTexto)
            val candidatos = jsonRespuesta.optJSONArray("candidates") ?: run {
                runOnUiThread { agregarLog("ERR IA: sin candidates en respuesta") }
                return null
            }
            val primerCandidato = candidatos.optJSONObject(0) ?: return null
            val contenido = primerCandidato.optJSONObject("content") ?: return null
            val partes = contenido.optJSONArray("parts") ?: return null
            val textoModelo = partes.optJSONObject(0)?.optString("text")?.trim()?.uppercase(Locale.ROOT)

            when (textoModelo) {
                "ON", "OFF", "STAT", "NONE" -> textoModelo
                else -> {
                    runOnUiThread { agregarLog("ERR IA: respuesta inesperada -> \"$textoModelo\"") }
                    null
                }
            }
        } catch (e: Exception) {
            runOnUiThread {
                agregarLog("ERR IA (${e.javaClass.simpleName}): ${e.message}")
            }
            null
        }
    }

    private fun iniciarReconocimientoVoz() {
        if (!verificarYSolicitarPermisos()) return

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CL")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Di: Encender, Apagar o Estado")
        }
        try {
            vozLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Tu dispositivo no soporta reconocimiento de voz", Toast.LENGTH_SHORT).show()
        }
    }

    private fun actualizarEstadoUI(estaConectado: Boolean) {
        btnConectar.isEnabled = true
        if (estaConectado) {
            tvEstadoConexion.text = getString(R.string.estado_conectado, NOMBRE_DISPOSITIVO)
            btnConectar.text = "Desconectar"
        } else {
            tvEstadoConexion.text = "Desconectado"
            btnConectar.text = "Conectar Bluetooth"
        }
    }

    private fun agregarLog(mensaje: String) {
        tvLog.append("$mensaje\n")
        val scrollAmount = tvLog.layout?.let {
            it.getLineTop(tvLog.lineCount) - tvLog.height
        } ?: 0
        if (scrollAmount > 0) {
            tvLog.scrollTo(0, scrollAmount)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        conectado = false
        cerrarRecursosSilencioso()
    }
}