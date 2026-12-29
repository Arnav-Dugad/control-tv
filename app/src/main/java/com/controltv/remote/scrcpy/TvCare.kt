package com.controltv.remote.scrcpy

import org.json.JSONArray

/** How full the TV is, and what each app takes up, in bytes. The TV measures its apps about once a day. */
data class TvCare(val total: Long, val free: Long, val sizes: Map<String, Long>) {
    val used get() = (total - free).coerceAtLeast(0)

    companion object {
        const val COMMAND = "df -k /data; dumpsys diskstats"

        fun parse(output: String): TvCare? {
            val lines = output.lines()
            // Filesystem, size, used, available, percentage, place
            val data = lines.map { it.trim().split(Regex("\\s+")) }.firstOrNull { it.size >= 6 && it[1].toLongOrNull() != null && it[4].endsWith("%") } ?: return null
            fun list(name: String) = lines.firstOrNull { it.trim().startsWith("$name: [") }?.let { runCatching { JSONArray(it.substringAfter(": ")) }.getOrNull() }
            val names = list("Package Names")
            val parts = listOf("App Sizes", "App Data Sizes", "Cache Sizes").mapNotNull(::list)
            val sizes = if (names == null) emptyMap() else (0 until names.length()).associate { i -> names.getString(i) to parts.sumOf { it.optLong(i) } }
            return TvCare(data[1].toLong() * 1024, data[3].toLong() * 1024, sizes)
        }
    }
}
