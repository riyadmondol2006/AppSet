package com.riyadm.appset.core

/** The colon separated list Android stores in `enabled_accessibility_services`. */
object AccessibilityServices {
    fun parse(value: String?): List<String> =
        value.orEmpty().split(':').map(String::trim).filter { it.contains('/') }.distinctBy(::normalize)

    fun format(services: List<String>): String = services.joinToString(":")

    fun contains(value: String?, service: String): Boolean =
        parse(value).any { normalize(it) == normalize(service) }

    fun add(value: String?, service: String): String =
        if (contains(value, service)) format(parse(value)) else format(parse(value) + service)

    /** Android writes the same component both as `pkg/.Cls` and `pkg/pkg.Cls`. */
    fun normalize(service: String): String {
        val packageName = service.substringBefore('/')
        val className = service.substringAfter('/', "")
        return if (className.startsWith(".")) "$packageName/$packageName$className" else service
    }
}
