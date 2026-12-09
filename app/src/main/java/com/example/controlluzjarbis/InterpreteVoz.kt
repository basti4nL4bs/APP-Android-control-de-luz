package com.example.controlluzjarbis

import java.text.Normalizer

object InterpreteVoz {

    fun normalizarTexto(texto: String): String {
        val sinTildes = Normalizer.normalize(texto.lowercase().trim(), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return sinTildes.replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun interpretarRespaldoLocal(textoOriginal: String): String {
        val t = normalizarTexto(textoOriginal)
        if (t.isEmpty()) return "NONE"

        // Evita falsos positivos ante negaciones simples
        val tieneNegacion = Regex("\\b(no|nunca|jamas|nada de)\\b").containsMatchIn(t)
        if (tieneNegacion) return "NONE"

        val esEstado = Regex("\\b(estado|cuanta luz|sensor|como esta|revisa|consulta|lectura|como esta la luz|en que estado esta)\\b")
            .containsMatchIn(t)
        if (esEstado) return "STAT"

        val esEncender = Regex("\\b(enciende|encender|prende|prender|activa|activar|abre|luz on|ilumina|ayudame con la iluminacion)\\b")
            .containsMatchIn(t)
        if (esEncender) return "ON"

        val esApagar = Regex("\\b(apaga|apagar|corta|cortar|desactiva|desactivar|cierra|luz off|baja|baja la luz|ayudame con la oscuridad)\\b")
            .containsMatchIn(t)
        if (esApagar) return "OFF"

        return "NONE"
    }
}