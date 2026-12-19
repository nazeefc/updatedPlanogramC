package com.impulse.tamimi.tamimimerchandising.planogram.data

import java.io.BufferedReader

/**
 * Minimal RFC 4180 reader: handles quoted fields, embedded commas, doubled quotes
 * and newlines inside quotes. Enough for the sheets exported from the workbook.
 */
internal object Csv {

    /** Reads the whole file and returns one map of column name -> value per data row. */
    fun rows(reader: BufferedReader): List<Map<String, String>> {
        val records = records(reader)
        if (records.isEmpty()) return emptyList()
        val header = records.first()
        return records.drop(1).map { record ->
            buildMap {
                header.forEachIndexed { i, name ->
                    put(name.trim(), record.getOrElse(i) { "" })
                }
            }
        }
    }

    private fun records(reader: BufferedReader): List<List<String>> {
        val out = mutableListOf<List<String>>()
        var record = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var pendingRecord = false

        fun endField() {
            record.add(field.toString())
            field.setLength(0)
        }

        fun endRecord() {
            endField()
            if (record.size > 1 || record.first().isNotBlank()) out.add(record)
            record = mutableListOf()
        }

        while (true) {
            val read = reader.read()
            if (read == -1) break
            val ch = read.toChar()
            pendingRecord = true
            when {
                inQuotes && ch == '"' -> {
                    reader.mark(1)
                    val next = reader.read()
                    if (next != -1 && next.toChar() == '"') {
                        field.append('"')
                    } else {
                        inQuotes = false
                        if (next != -1) reader.reset()
                    }
                }

                inQuotes -> field.append(ch)
                ch == '"' -> inQuotes = true
                ch == ',' -> endField()
                ch == '\r' -> Unit
                ch == '\n' -> {
                    endRecord()
                    pendingRecord = false
                }

                else -> field.append(ch)
            }
        }
        if (pendingRecord || field.isNotEmpty()) endRecord()
        return out
    }
}

/** Treats the literal "NULL" the sheet export writes as a missing value. */
internal fun String?.orNullIfBlank(): String? {
    val v = this?.trim().orEmpty()
    return if (v.isEmpty() || v.equals("NULL", ignoreCase = true)) null else v
}
