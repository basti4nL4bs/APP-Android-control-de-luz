package com.example.controlluzjarbis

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
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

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
    private var secuencia: Int = 1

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
                ?.lowercase()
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

        inicializarVistas()
        configurarEventos()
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
                // Cancelar descubrimiento acelera y estabiliza la conexión RFCOMM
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
                    // Solicita el estado inicial apenas se conecta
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
        val seqActual = secuencia
        secuencia = if (secuencia >= 255) 1 else secuencia + 1

        val trama = "C $seqActual $verbo\n"
        agregarLog("TX -> ${trama.trim()}")

        if (!conectado || outputStream == null) {
            // Modo simulación local cuando el hardware aún no está conectado
            when (verbo) {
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
        // Formato esperado desde Arduino: R <seq>|<STATE>|<ADC>
        if (!trama.startsWith("R ")) return

        val contenido = trama.removePrefix("R ").trim()
        val partes = contenido.split("|")
        if (partes.size == 3) {
            val seqResp = partes[0].trim()
            val estado = partes[1].trim()
            val adc = partes[2].trim()
            tvEstadoLuz.text = getString(R.string.lampara_estado_info, estado, adc)
            agregarLog("Estado actualizado [Seq $seqResp]: Luz=$estado | LDR=$adc")
        } else {
            agregarLog("Trama RX con formato inesperado: $trama")
        }
    }

    /**
     * Punto de extensión para Etapa 2/3:
     * Actualmente resuelve intenciones localmente; aquí se puede conectar
     * la llamada HTTP a la IA en la nube para interpretar lenguaje natural complejo.
     */
    private fun procesarComandoVoz(texto: String) {
        when {
            texto.contains("encender") || texto.contains("prender") || texto.contains("enciende") || texto.contains("prende") -> {
                enviarTrama("ON")
            }
            texto.contains("apagar") || texto.contains("apaga") -> {
                enviarTrama("OFF")
            }
            texto.contains("estado") || texto.contains("cómo está") || texto.contains("como esta") || texto.contains("luz") -> {
                enviarTrama("STAT")
            }
            else -> {
                agregarLog("Comando local no reconocido: \"$texto\"")
                Toast.makeText(this, "Comando no reconocido: $texto", Toast.LENGTH_SHORT).show()
            }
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