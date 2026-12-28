package com.controltv.remote.scrcpy

data class TvApp(val name: String, val packageName: String, val isSystem: Boolean) {
    companion object {
        private val START = Regex("""^ ([*-]) (.*)$""")
        private val PACKAGE = Regex("""^[A-Za-z]\w*(\.\w+)+$""")

        /** Parses scrcpy's app list. Names of 30+ characters push the package onto the next line. */
        fun parse(output: String): List<TvApp> {
            val apps = mutableListOf<TvApp>()
            var pending: Pair<String, Boolean>? = null
            for (line in output.lines()) {
                val match = START.find(line)
                val body = (match?.groupValues?.get(2) ?: line).trimEnd()
                val last = body.substringAfterLast(' ')
                val system = match?.groupValues?.get(1) == "*"
                val name = body.substringBeforeLast(' ', "").trim()
                if (match != null) {
                    pending = null
                    if (PACKAGE.matches(last) && name.isNotEmpty()) apps += TvApp(name, last, system)
                    else pending = body.trim() to system
                } else if (pending != null && PACKAGE.matches(last)) {
                    apps += TvApp(pending.first, last, pending.second)
                    pending = null
                }
            }
            return apps.sortedBy { it.name.lowercase() }
        }
    }
}
