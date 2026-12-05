package com.example.controlluzjarbis

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.text.method.ScrollingMovementMethod
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.controlluzjarbis.datos.BaseDatos
import com.example.controlluzjarbis.datos.Registro
import com.example.controlluzjarbis.datos.Sincronizador
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executors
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
    private lateinit var btnHistorial: Button
    private lateinit var btnCerrarSesion: Button

    private var bluetoothSocket: BluetoothSocket? = null
    private var outputStream: OutputStream? = null
    private var inputStream: InputStream? = null

    @Volatile
    private var conectado = false
    @Volatile
    private var conectando = false
    @Volatile
    private var cerrando = false
    private var secuencia: Int = 1
    private val candadoConexion = Any()

    // Etapa 1: latido y reconexión (todo esto se usa solo desde el hilo principal)
    private val manejador = Handler(Looper.getMainLooper())
    private var ordenPendiente: Int? = null
    private var ordenPendienteDesde = 0L
    private var seqLatido: Int? = null
    private var ultimoEstado: String? = null
    private var reconexionActiva = false
    private var intentosReconexion = 0

    // Etapa 6: volcado del registro sin conexión del Arduino (C|seq|LOG)
    private var seqLog: Int? = null
    private var lineasLog = 0

    // Etapa 5: Room se usa fuera del hilo principal
    private val ejecutorBd = Executors.newSingleThreadExecutor()

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val NOMBRE_DISPOSITIVO = "LUZACT"
        private const val INTERVALO_LATIDO_MS = 3_000L
        private const val INTERVALO_RECONEXION_MS = 5_000L
        // Si una orden no recibe respuesta en este tiempo, se libera para que siga el latido
        private const val ESPERA_MAXIMA_RESPUESTA_MS = 4_000L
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

    // Etapa 6: sincroniza con Firestore cuando vuelve internet
    private val callbackRed = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            Sincronizador.sincronizar(applicationContext)
        }
    }

    // Etapa 1: STAT cada 3 s mientras haya conexión y ninguna orden pendiente
    private val latido = object : Runnable {
        override fun run() {
            if (conectado) {
                val pendiente = ordenPendiente
                if (pendiente != null &&
                    System.currentTimeMillis() - ordenPendienteDesde > ESPERA_MAXIMA_RESPUESTA_MS
                ) {
                    agregarLog("Sin respuesta a Seq $pendiente; se libera la orden.")
                    liberarOrdenPendiente()
                }
                if (ordenPendiente == null) {
                    enviarTrama("STAT", silencioso = true)
                }
                manejador.postDelayed(this, INTERVALO_LATIDO_MS)
            }
        }
    }

    // Etapa 1: reintento automático de conexión cada 5 s
    private val reintento = Runnable {
        if (!cerrando && !conectado && reconexionActiva) {
            intentosReconexion++
            tvEstadoConexion.text = getString(R.string.estado_reconectando, NOMBRE_DISPOSITIVO, intentosReconexion)
            conectarBluetooth(automatico = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        inicializarVistas()
        configurarEventos()
        verificarYSolicitarPermisos()

        // Etapa 6: revisa pendientes al abrir y cada vez que vuelve internet
        Sincronizador.sincronizar(this)
        getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(callbackRed)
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
        btnHistorial = findViewById(R.id.btnHistorial)
        btnCerrarSesion = findViewById(R.id.btnCerrarSesion)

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
        btnHistorial.setOnClickListener {
            startActivity(Intent(this, HistorialActivity::class.java))
        }
        btnCerrarSesion.setOnClickListener { cerrarSesion() }
    }

    private fun permisosFaltantes(): List<String> {
        val requeridos = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            requeridos.add(Manifest.permission.BLUETOOTH_CONNECT)
            requeridos.add(Manifest.permission.BLUETOOTH_SCAN)
        }
        return requeridos.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
    }

    private fun verificarYSolicitarPermisos(): Boolean {
        val faltantes = permisosFaltantes()
        return if (faltantes.isNotEmpty()) {
            permisosLauncher.launch(faltantes.toTypedArray())
            false
        } else {
            true
        }
    }

    /**
     * @param automatico true cuando lo llama el reintento: no abre diálogos
     * (permisos, activar Bluetooth) y, si falla, programa otro intento.
     */
    @SuppressLint("MissingPermission")
    private fun conectarBluetooth(automatico: Boolean = false) {
        if (conectando || conectado) return

        if (automatico) {
            if (permisosFaltantes().isNotEmpty()) {
                agregarLog("Reintento sin permisos de Bluetooth.")
                programarReconexion()
                return
            }
        } else {
            if (!verificarYSolicitarPermisos()) return
            // Un intento manual reemplaza al reintento programado
            manejador.removeCallbacks(reintento)
        }

        val bluetoothManager = getSystemService(BluetoothManager::class.java)
        val adapter: BluetoothAdapter? = bluetoothManager?.adapter

        if (adapter == null) {
            agregarLog("ERROR: Este dispositivo no soporta Bluetooth.")
            cancelarReconexion()
            return
        }

        if (!adapter.isEnabled) {
            if (automatico) {
                agregarLog("Bluetooth apagado; se reintenta en 5 s.")
                programarReconexion()
            } else {
                val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                activarBtLauncher.launch(enableBtIntent)
            }
            return
        }

        val dispositivo = adapter.bondedDevices?.find { it.name == NOMBRE_DISPOSITIVO }
        if (dispositivo == null) {
            agregarLog("ERROR: '$NOMBRE_DISPOSITIVO' no está emparejado en Ajustes > Bluetooth.")
            if (automatico) {
                programarReconexion()
            } else {
                Toast.makeText(this, "Empareja '$NOMBRE_DISPOSITIVO' en Bluetooth primero", Toast.LENGTH_LONG).show()
            }
            return
        }

        conectando = true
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

                if (cerrando) {
                    try { socket.close() } catch (_: IOException) {}
                    conectando = false
                    return@thread
                }

                bluetoothSocket = socket
                outputStream = socket.outputStream
                inputStream = socket.inputStream
                conectado = true
                conectando = false

                runOnUiThread {
                    cancelarReconexion()
                    actualizarEstadoUI(true)
                    // La primera lectura de cada conexión se guarda como punto de partida
                    ultimoEstado = null
                    agregarLog("¡Enlace SPP establecido con $NOMBRE_DISPOSITIVO!")
                    // Etapa 6: al (re)conectar se pide el registro sin conexión.
                    // El Arduino termina el volcado con una R, que trae el estado actual.
                    enviarTrama("LOG")
                    iniciarLatido()
                }

                escucharRespuestas()
            } catch (e: Exception) {
                conectado = false
                conectando = false
                cerrarRecursosSilencioso()
                runOnUiThread {
                    actualizarEstadoUI(false)
                    tvEstadoConexion.text = getString(R.string.estado_error)
                    agregarLog("Fallo conexión: ${e.message}")
                    if (automatico && reconexionActiva) {
                        programarReconexion()
                    }
                }
            }
        }
    }

    /** Desconexión pedida (botón, cerrar sesión): no reintenta. */
    private fun desconectarBluetooth(motivo: String) {
        synchronized(candadoConexion) { conectado = false }
        cerrarRecursosSilencioso()
        runOnUiThread {
            cancelarReconexion()
            detenerLatido()
            actualizarEstadoUI(false)
            agregarLog(motivo)
        }
    }

    /** Conexión perdida por error de lectura o escritura: reintenta cada 5 s. */
    private fun perderConexion(motivo: String) {
        synchronized(candadoConexion) {
            if (!conectado) return
            conectado = false
        }
        cerrarRecursosSilencioso()
        runOnUiThread {
            detenerLatido()
            actualizarEstadoUI(false)
            agregarLog(motivo)
            programarReconexion()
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

    // --- Etapa 1: latido y reconexión ---

    private fun iniciarLatido() {
        manejador.removeCallbacks(latido)
        manejador.postDelayed(latido, INTERVALO_LATIDO_MS)
    }

    private fun detenerLatido() {
        manejador.removeCallbacks(latido)
        liberarOrdenPendiente()
    }

    private fun liberarOrdenPendiente() {
        ordenPendiente = null
        seqLatido = null
        if (seqLog != null) {
            seqLog = null
            lineasLog = 0
        }
    }

    private fun programarReconexion() {
        if (cerrando) return
        reconexionActiva = true
        tvEstadoConexion.text = getString(R.string.estado_reintento_programado)
        manejador.removeCallbacks(reintento)
        manejador.postDelayed(reintento, INTERVALO_RECONEXION_MS)
    }

    private fun cancelarReconexion() {
        reconexionActiva = false
        intentosReconexion = 0
        manejador.removeCallbacks(reintento)
    }

    // --- Envío y recepción ---

    /** @param silencioso true para el STAT del latido: no llena el monitor de tramas. */
    private fun enviarTrama(verbo: String, silencioso: Boolean = false) {
        val seqActual = secuencia
        secuencia = if (secuencia >= 255) 1 else secuencia + 1

        // Etapa 2: checksum *HH antes del salto de línea
        val trama = Protocolo.conChecksum("C|$seqActual|$verbo") + "\n"
        if (!silencioso) agregarLog("TX -> ${trama.trim()}")

        if (!conectado || outputStream == null) {
            // Modo simulación local cuando el hardware aún no está conectado
            when (verbo) {
                "ON" -> tvEstadoLuz.text = getString(R.string.lampara_encendida_simulado)
                "OFF" -> tvEstadoLuz.text = getString(R.string.lampara_apagada_simulado)
                "STAT", "LOG" -> agregarLog("Sin enlace físico activo.")
            }
            return
        }

        ordenPendiente = seqActual
        ordenPendienteDesde = System.currentTimeMillis()
        seqLatido = if (silencioso) seqActual else null
        if (verbo == "LOG") {
            seqLog = seqActual
            lineasLog = 0
        }

        thread(name = "BT-TX-Thread") {
            try {
                synchronized(this) {
                    outputStream?.write(trama.toByteArray(Charsets.US_ASCII))
                    outputStream?.flush()
                }
            } catch (e: Exception) {
                perderConexion("Error TX (enlace perdido): ${e.message}")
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
                    perderConexion("El dispositivo remoto cerró la conexión.")
                    break
                }

                val fragmento = String(buffer, 0, bytesLeidos, Charsets.US_ASCII)
                acumulador.append(fragmento)

                var indiceSalto = acumulador.indexOf("\n")
                while (indiceSalto != -1) {
                    val linea = acumulador.substring(0, indiceSalto).trim()
                    acumulador.delete(0, indiceSalto + 1)

                    if (linea.isNotEmpty()) {
                        runOnUiThread { procesarLinea(linea) }
                    }
                    indiceSalto = acumulador.indexOf("\n")
                }
            } catch (e: Exception) {
                if (conectado) {
                    perderConexion("Conexión interrumpida: ${e.message}")
                }
                break
            }
        }
    }

    private fun procesarLinea(lineaCruda: String) {
        // Etapa 2: si trae *HH se valida; si no cuadra, se descarta
        val linea = Protocolo.validar(lineaCruda)
        if (linea == null) {
            agregarLog("RX descartada (checksum inválido): $lineaCruda")
            return
        }

        if (linea.startsWith("L|")) {
            agregarLog("RX <- $lineaCruda")
            procesarLineaLog(linea)
        } else {
            procesarRespuesta(linea, lineaCruda)
        }
    }

    private fun procesarRespuesta(trama: String, tramaCruda: String) {
        // Formato esperado desde Arduino: R|<seq>|<STATE>|<ADC>  (error: R|0|ERR|<ADC>)
        val partes = trama.split("|").map { it.trim() }
        val seqResp = partes.getOrNull(1)?.toIntOrNull()
        if (partes.size != 4 || partes[0] != "R" || seqResp == null) {
            agregarLog("RX <- $tramaCruda")
            agregarLog("Trama RX con formato inesperado: $trama")
            return
        }

        val estado = partes[2]
        val adc = partes[3]

        // Una respuesta del latido sin cambios no se muestra, para no llenar el monitor
        val esLatido = seqResp == seqLatido
        val mostrar = !esLatido || estado != ultimoEstado

        if (seqResp == seqLog) {
            agregarLog("Registro sin conexión recibido: $lineasLog líneas.")
        }
        if (seqResp == ordenPendiente || estado == "ERR") {
            liberarOrdenPendiente()
        }

        when (estado) {
            "ERR" -> {
                agregarLog("RX <- $tramaCruda")
                agregarLog("Error informado por Arduino [Seq $seqResp]: LDR=$adc")
            }
            "ON", "OFF" -> {
                val adcNumero = adc.toIntOrNull()
                if (adcNumero == null) {
                    agregarLog("RX <- $tramaCruda")
                    agregarLog("Trama RX con ADC inválido: $trama")
                    return
                }
                tvEstadoLuz.text = getString(R.string.lampara_estado_info, estado, adc)
                if (mostrar) {
                    agregarLog("RX <- $tramaCruda")
                    agregarLog("Estado actualizado [Seq $seqResp]: Luz=$estado | LDR=$adc")
                }
                // Etapa 5: se guarda solo cuando la luz cambia (y la primera lectura de
                // cada conexión), para no escribir en Room y Firestore cada 3 s
                val cambio = estado != ultimoEstado
                ultimoEstado = estado
                if (cambio) {
                    guardarRegistro(
                        Registro(
                            timestamp = System.currentTimeMillis(),
                            seq = seqResp,
                            estado = estado,
                            adc = adcNumero,
                            origen = Registro.ORIGEN_VIVO
                        )
                    )
                }
            }
            else -> {
                agregarLog("RX <- $tramaCruda")
                agregarLog("Trama RX con estado desconocido: $trama")
            }
        }
    }

    /** Etapa 6: línea del registro sin conexión, L|<segundos_atras>|<ON/OFF>|<ADC>. */
    private fun procesarLineaLog(trama: String) {
        val partes = trama.split("|").map { it.trim() }
        val segundosAtras = partes.getOrNull(1)?.toLongOrNull()
        val estado = partes.getOrNull(2)
        val adc = partes.getOrNull(3)?.toIntOrNull()
        if (partes.size != 4 || segundosAtras == null || adc == null || (estado != "ON" && estado != "OFF")) {
            agregarLog("Línea de registro con formato inesperado: $trama")
            return
        }

        // El volcado sigue vivo: se renueva la espera de la orden LOG
        ordenPendienteDesde = System.currentTimeMillis()
        lineasLog++

        guardarRegistro(
            Registro(
                timestamp = System.currentTimeMillis() - segundosAtras * 1000,
                seq = seqLog ?: 0,
                estado = estado,
                adc = adc,
                origen = Registro.ORIGEN_LOG
            )
        )
    }

    /** Etapa 5 y 6: guarda en Room y avisa al sincronizador. */
    private fun guardarRegistro(registro: Registro) {
        val app = applicationContext
        ejecutorBd.execute {
            BaseDatos.obtener(app).registroDao().insertar(registro)
            Sincronizador.sincronizar(app)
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

    // --- Etapa 4: cerrar sesión ---

    private fun cerrarSesion() {
        desconectarBluetooth("Sesión cerrada.")
        val intent = Intent(this, LoginActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        startActivity(intent)
        finish()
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
        // Al salir: se detienen latido y reintentos y se cierra el socket
        cerrando = true
        manejador.removeCallbacksAndMessages(null)
        conectado = false
        cerrarRecursosSilencioso()
        try {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callbackRed)
        } catch (_: IllegalArgumentException) {}
        ejecutorBd.shutdown()
    }
}
