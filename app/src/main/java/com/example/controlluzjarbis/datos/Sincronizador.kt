package com.example.controlluzjarbis.datos

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sube a Firestore (colección "registros") los registros con sincronizado = false
 * y los marca como sincronizados. El id del documento es <instalación>-<id local>,
 * así que reintentar una subida no duplica datos.
 */
object Sincronizador {

    private const val TAG = "Sincronizador"
    private const val COLECCION = "registros"
    private const val TAMANO_LOTE = 400 // Firestore admite hasta 500 escrituras por lote

    private val ejecutor = Executors.newSingleThreadExecutor()
    private val enCurso = AtomicBoolean(false)

    @Volatile
    private var repetir = false

    fun sincronizar(context: Context) {
        val app = context.applicationContext
        if (!hayInternet(app)) return
        if (!enCurso.compareAndSet(false, true)) {
            // Ya hay una subida en curso: se repite al terminar
            repetir = true
            return
        }

        ejecutor.execute {
            val dao = BaseDatos.obtener(app).registroDao()
            val pendientes = dao.pendientes(TAMANO_LOTE)
            if (pendientes.isEmpty()) {
                terminar(app, exito = true)
                return@execute
            }

            val firestore = FirebaseFirestore.getInstance()
            val instalacion = idInstalacion(app)
            val lote = firestore.batch()
            for (r in pendientes) {
                val documento = firestore.collection(COLECCION).document("$instalacion-${r.id}")
                lote.set(
                    documento,
                    mapOf(
                        "timestamp" to r.timestamp,
                        "seq" to r.seq,
                        "estado" to r.estado,
                        "adc" to r.adc,
                        "origen" to r.origen,
                        "instalacion" to instalacion
                    )
                )
            }

            lote.commit()
                .addOnSuccessListener {
                    ejecutor.execute {
                        dao.marcarSincronizados(pendientes.map { it.id })
                        Log.i(TAG, "Sincronizados ${pendientes.size} registros.")
                        if (pendientes.size == TAMANO_LOTE) repetir = true
                        terminar(app, exito = true)
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "No se pudo sincronizar: ${e.message}")
                    terminar(app, exito = false)
                }
        }
    }

    private fun terminar(app: Context, exito: Boolean) {
        enCurso.set(false)
        val otraVez = repetir && exito
        repetir = false
        if (otraVez) sincronizar(app)
    }

    private fun hayInternet(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val capacidades = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return capacidades.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun idInstalacion(context: Context): String {
        val prefs = context.getSharedPreferences("instalacion", Context.MODE_PRIVATE)
        return prefs.getString("id", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("id", it).apply()
        }
    }
}
