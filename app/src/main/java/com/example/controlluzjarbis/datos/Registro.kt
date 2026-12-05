package com.example.controlluzjarbis.datos

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import android.content.Context

/** Una lectura del Arduino: en vivo (respuesta R) o del registro sin conexión (línea L). */
@Entity(tableName = "registros")
data class Registro(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val seq: Int,
    val estado: String,
    val adc: Int,
    val origen: String,
    val sincronizado: Boolean = false
) {
    companion object {
        const val ORIGEN_VIVO = "VIVO"
        const val ORIGEN_LOG = "LOG"
    }
}

@Dao
interface RegistroDao {
    @Insert
    fun insertar(registro: Registro): Long

    @Query("SELECT * FROM registros ORDER BY timestamp DESC, id DESC LIMIT :cantidad")
    fun ultimos(cantidad: Int): List<Registro>

    @Query("SELECT * FROM registros WHERE sincronizado = 0 ORDER BY id LIMIT :cantidad")
    fun pendientes(cantidad: Int): List<Registro>

    @Query("UPDATE registros SET sincronizado = 1 WHERE id IN (:ids)")
    fun marcarSincronizados(ids: List<Long>)
}

@Database(entities = [Registro::class], version = 1, exportSchema = false)
abstract class BaseDatos : RoomDatabase() {
    abstract fun registroDao(): RegistroDao

    companion object {
        @Volatile
        private var instancia: BaseDatos? = null

        fun obtener(context: Context): BaseDatos =
            instancia ?: synchronized(this) {
                instancia ?: Room.databaseBuilder(
                    context.applicationContext,
                    BaseDatos::class.java,
                    "control_luz.db"
                ).build().also { instancia = it }
            }
    }
}
