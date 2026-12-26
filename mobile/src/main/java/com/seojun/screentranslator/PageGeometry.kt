package com.seojun.screentranslator

/** Pure page calculations, shared by decoding and OCR and testable without Android. */
object PageGeometry {
    fun decodeSize(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0)
        val scale = minOf(1.0, 2400.0 / width, 16000.0 / height,
            kotlin.math.sqrt(12_000_000.0 / (width.toDouble() * height)))
        return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
    }

    fun strips(height: Int): List<IntRange> {
        require(height > 0)
        val result = mutableListOf<IntRange>()
        var top = 0
        while (true) {
            val end = minOf(height.toLong(), top.toLong() + 2000).toInt()
            result.add(top until end)
            if (end == height) break
            top = end - 240
        }
        return result
    }

    // Numeric runs compare without conversion to an integer (archive names can be arbitrary).
    val pageOrder = Comparator<String> { a, b ->
        val left = Regex("[0-9]+|[^0-9]+").findAll(a.lowercase(java.util.Locale.ROOT)).map { it.value }.toList()
        val right = Regex("[0-9]+|[^0-9]+").findAll(b.lowercase(java.util.Locale.ROOT)).map { it.value }.toList()
        var order = 0
        for (i in 0 until minOf(left.size, right.size)) {
            val x = left[i]; val y = right[i]
            order = if (x[0].isDigit() && y[0].isDigit()) {
                val nx = x.trimStart('0').ifEmpty { "0" }; val ny = y.trimStart('0').ifEmpty { "0" }
                nx.length.compareTo(ny.length).takeIf { it != 0 } ?: nx.compareTo(ny)
            } else x.compareTo(y)
            if (order != 0) break
        }
        if (order != 0) order else left.size.compareTo(right.size).takeIf { it != 0 } ?: a.compareTo(b)
    }
}
