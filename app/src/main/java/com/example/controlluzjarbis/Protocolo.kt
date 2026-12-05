package com.example.controlluzjarbis

/**
 * Checksum del protocolo serial: `*HH` al final de la trama, donde HH es el XOR
 * de todos los caracteres (sin el salto de línea) en hexadecimal de 2 dígitos.
 * Ejemplo: "C|12|ON" -> "C|12|ON*41".
 */
object Protocolo {

    fun checksum(cuerpo: String): String {
        var x = 0
        for (c in cuerpo) {
            x = x xor c.code
        }
        return "%02X".format(x and 0xFF)
    }

    fun conChecksum(cuerpo: String): String = "$cuerpo*${checksum(cuerpo)}"

    /**
     * Devuelve la trama sin el `*HH` si el checksum cuadra, o la misma línea si no trae `*`.
     * Devuelve null si trae checksum y no cuadra (la línea se descarta).
     */
    fun validar(linea: String): String? {
        val indice = linea.lastIndexOf('*')
        if (indice == -1) return linea

        val cuerpo = linea.substring(0, indice)
        val recibido = linea.substring(indice + 1).trim()
        return if (recibido.equals(checksum(cuerpo), ignoreCase = true)) cuerpo else null
    }
}
