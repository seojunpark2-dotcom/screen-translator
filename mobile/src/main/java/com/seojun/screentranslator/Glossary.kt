package com.seojun.screentranslator

/** Protect user-defined names before translation. A replacement is never re-scanned. */
internal class Glossary(entries: Map<String, String>) {
    private val terms = entries.filter { it.key.isNotBlank() && it.value.isNotBlank() }
        .entries.sortedByDescending { it.key.length }.groupBy { it.key.first() }

    fun translate(text: String, translateRest: (String) -> String): String {
        if (terms.isEmpty()) return translateRest(text)
        val result = StringBuilder()
        var start = 0
        var i = 0
        fun appendRest(end: Int) {
            val segment = text.substring(start, end)
            if (segment.none(Char::isLetter)) {
                result.append(segment)
                return
            }
            result.append(segment.takeWhile(Char::isWhitespace))
            result.append(translateRest(segment.trim()))
            result.append(segment.takeLastWhile(Char::isWhitespace))
        }
        while (i < text.length) {
            val term = terms[text[i]]?.firstOrNull { (name, _) ->
                text.startsWith(name, i) &&
                    !(name.first().westernWord() && text.getOrNull(i - 1).westernWord()) &&
                    !(name.last().westernWord() && text.getOrNull(i + name.length).westernWord())
            }
            if (term == null) {
                i++
                continue
            }
            appendRest(i)
            result.append(term.value)
            i += term.key.length
            start = i
        }
        if (start == 0) return translateRest(text)
        appendRest(text.length)
        return result.toString()
    }

    // Japanese and Korean names can have unspaced suffixes.
    private fun Char?.westernWord() = this != null &&
        (this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this == '_' || this == '+')
}
