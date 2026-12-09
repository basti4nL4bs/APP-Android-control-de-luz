package com.example.controlluzjarbis


sealed class RespuestaArduino {
    data class Ok(val seq: Int, val estado: String, val adc: Int) : RespuestaArduino()
    data class ErrorDispositivo(val adc: Int?) : RespuestaArduino()
    data class Invalida(val motivo: String) : RespuestaArduino()
}

class GestorSecuencia {
    private var actual = 0

    fun siguienteSeq(): Int {
        actual = if (actual >= 65535) 1 else actual + 1
        return actual
    }
}

object ProtocoloLuz {
    private val comandosValidos = setOf("ON", "OFF", "STAT")
    private val regexRespuesta = Regex("""^R\|(\d{1,5})\|(ON|OFF|ERR)\|(\d{1,4})$""")

    fun construirComando(seq: Int, cmd: String): String? {
        val cmdLimpio = cmd.trim().uppercase()
        if (seq !in 1..65535 || cmdLimpio !in comandosValidos) return null
        return "C|$seq|$cmdLimpio\n"
    }

    fun parsearRespuesta(lineaCruda: String): RespuestaArduino {
        val linea = lineaCruda.replace("\r", "").trim()
        if (linea.isEmpty()) return RespuestaArduino.Invalida("Trama vacía")

        val match = regexRespuesta.matchEntire(linea)
            ?: return RespuestaArduino.Invalida("Formato no coincide con contrato: $linea")

        val seq = match.groupValues[1].toIntOrNull()
            ?: return RespuestaArduino.Invalida("Seq inválido")
        val estado = match.groupValues[2]
        val adc = match.groupValues[3].toIntOrNull()
            ?: return RespuestaArduino.Invalida("ADC no numérico")

        if (adc !in 0..1023) {
            return RespuestaArduino.Invalida("ADC fuera de rango (0..1023): $adc")
        }

        if (seq == 0 && estado == "ERR") {
            return RespuestaArduino.ErrorDispositivo(adc)
        }

        if (seq !in 1..65535 || estado == "ERR") {
            return RespuestaArduino.Invalida("Combinación seq/estado inválida: $linea")
        }

        return RespuestaArduino.Ok(seq = seq, estado = estado, adc = adc)
    }
}