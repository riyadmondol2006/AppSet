package com.riyadm.appset.core

/** A dotted release number such as `1.4.27`. A leading `v` and any suffix are ignored. */
data class AppVersion(val parts: List<Int>) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int {
        for (index in 0 until maxOf(parts.size, other.parts.size)) {
            val difference = parts.getOrElse(index) { 0 }.compareTo(other.parts.getOrElse(index) { 0 })
            if (difference != 0) return difference
        }
        return 0
    }

    override fun toString(): String = parts.joinToString(".")

    companion object {
        private val pattern = Regex("""^[vV]?(\d{1,6}(?:\.\d{1,6}){0,3})(?:[-+].*)?$""")

        fun parse(text: String): AppVersion? =
            pattern.find(text.trim())?.groupValues?.get(1)?.split('.')?.map(String::toInt)?.let(::AppVersion)
    }
}
