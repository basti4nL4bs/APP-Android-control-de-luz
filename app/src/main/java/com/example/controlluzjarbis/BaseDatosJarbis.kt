package com.example.controlluzjarbis

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RegistroHistorial(
    val id: Int,
    val fechaHora: String,
    val seq: Int,
    val estadoLuz: String,
    val valorAdc: Int,
    val origen: String
)

class BaseDatosJarbis(context: Context) :
    SQLiteOpenHelper(context, NOMBRE_BD, null, VERSION_BD) {

    companion object {
        private const val NOMBRE_BD = "control_luz_jarbis.db"
        private const val VERSION_BD = 1

        private const val TABLA_USUARIOS = "usuarios"
        private const val COL_USER_ID = "id"
        private const val COL_USUARIO = "usuario"
        private const val COL_CLAVE_HASH = "clave_hash"

        private const val TABLA_HISTORIAL = "historial_lecturas"
        private const val COL_HIST_ID = "id"
        private const val COL_FECHA_HORA = "fecha_hora"
        private const val COL_SEQ = "seq"
        private const val COL_ESTADO_LUZ = "estado_luz"
        private const val COL_VALOR_ADC = "valor_adc"
        private const val COL_ORIGEN = "origen"
    }

    override fun onCreate(db: SQLiteDatabase) {
        val crearUsuarios = """
            CREATE TABLE $TABLA_USUARIOS (
                $COL_USER_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_USUARIO TEXT UNIQUE NOT NULL,
                $COL_CLAVE_HASH TEXT NOT NULL
            )
        """.trimIndent()

        val crearHistorial = """
            CREATE TABLE $TABLA_HISTORIAL (
                $COL_HIST_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_FECHA_HORA TEXT NOT NULL,
                $COL_SEQ INTEGER NOT NULL,
                $COL_ESTADO_LUZ TEXT NOT NULL,
                $COL_VALOR_ADC INTEGER NOT NULL,
                $COL_ORIGEN TEXT NOT NULL
            )
        """.trimIndent()

        db.execSQL(crearUsuarios)
        db.execSQL(crearHistorial)

        // Usuario inicial por defecto para pruebas y demostración en clase:
        // Usuario: admin | Clave: 1234
        insertarUsuarioInterno(db, "admin", hashSha256("1234"))
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLA_HISTORIAL")
        db.execSQL("DROP TABLE IF EXISTS $TABLA_USUARIOS")
        onCreate(db)
    }

    private fun insertarUsuarioInterno(db: SQLiteDatabase, usuario: String, claveHash: String) {
        val valores = ContentValues().apply {
            put(COL_USUARIO, usuario.trim().lowercase(Locale.ROOT))
            put(COL_CLAVE_HASH, claveHash)
        }
        db.insertWithOnConflict(TABLA_USUARIOS, null, valores, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun registrarUsuario(usuario: String, clavePlana: String): Boolean {
        val userLimpio = usuario.trim().lowercase(Locale.ROOT)
        if (userLimpio.isEmpty() || clavePlana.isEmpty()) return false

        val db = writableDatabase
        val valores = ContentValues().apply {
            put(COL_USUARIO, userLimpio)
            put(COL_CLAVE_HASH, hashSha256(clavePlana))
        }
        val resultado = db.insertWithOnConflict(
            TABLA_USUARIOS,
            null,
            valores,
            SQLiteDatabase.CONFLICT_IGNORE
        )
        return resultado != -1L
    }

    fun validarCredenciales(usuario: String, clavePlana: String): Boolean {
        val userLimpio = usuario.trim().lowercase(Locale.ROOT)
        if (userLimpio.isEmpty() || clavePlana.isEmpty()) return false

        val hashIngresado = hashSha256(clavePlana)
        val db = readableDatabase
        val cursor = db.query(
            TABLA_USUARIOS,
            arrayOf(COL_CLAVE_HASH),
            "$COL_USUARIO = ?",
            arrayOf(userLimpio),
            null,
            null,
            null
        )

        cursor.use {
            if (!it.moveToFirst()) return false
            val hashGuardado = it.getString(0)
            return hashGuardado == hashIngresado
        }
    }

    fun guardarLectura(seq: Int, estadoLuz: String, valorAdc: Int, origen: String = "ARDUINO") {
        val db = writableDatabase
        val ahora = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val valores = ContentValues().apply {
            put(COL_FECHA_HORA, ahora)
            put(COL_SEQ, seq)
            put(COL_ESTADO_LUZ, estadoLuz.trim().uppercase(Locale.ROOT))
            put(COL_VALOR_ADC, valorAdc)
            put(COL_ORIGEN, origen)
        }
        db.insert(TABLA_HISTORIAL, null, valores)
    }

    fun obtenerHistorial(limite: Int = 30): List<RegistroHistorial> {
        val lista = mutableListOf<RegistroHistorial>()
        val db = readableDatabase
        val cursor = db.query(
            TABLA_HISTORIAL,
            arrayOf(
                COL_HIST_ID,
                COL_FECHA_HORA,
                COL_SEQ,
                COL_ESTADO_LUZ,
                COL_VALOR_ADC,
                COL_ORIGEN
            ),
            null,
            null,
            null,
            null,
            "$COL_HIST_ID DESC",
            limite.toString()
        )

        cursor.use {
            while (it.moveToNext()) {
                lista.add(
                    RegistroHistorial(
                        id = it.getInt(0),
                        fechaHora = it.getString(1),
                        seq = it.getInt(2),
                        estadoLuz = it.getString(3),
                        valorAdc = it.getInt(4),
                        origen = it.getString(5)
                    )
                )
            }
        }
        return lista
    }

    fun limpiarHistorial() {
        val db = writableDatabase
        db.delete(TABLA_HISTORIAL, null, null)
    }

    private fun hashSha256(texto: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(texto.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}