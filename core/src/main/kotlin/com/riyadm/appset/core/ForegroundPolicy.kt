package com.riyadm.appset.core

/** A window that just appeared, as reported by the accessibility service. */
data class WindowEvent(
    val packageName: String,
    val className: String?,
    /** Whether [className] is a real screen of that app. Null when Android will not say. */
    val isActivity: Boolean?,
    val isHome: Boolean = false,
    /** Whether the app may draw on top of others. Null when unknown. */
    val drawsOverlays: Boolean? = null,
)

enum class WindowVerdict { SWITCHED, SAME_APP, UNSURE }

/**
 * Decides whether a new window means the user switched apps.
 *
 * Keyboards, chat bubbles, permission dialogs and the notification shade all report a window from
 * another package while the user is still in the same app. Treating those as a switch would restore
 * settings in the middle of a login.
 */
class ForegroundPolicy(private val alwaysIgnored: Set<String>) {

    fun judge(event: WindowEvent, current: String?): WindowVerdict {
        val name = event.packageName
        if (name.isBlank() || name == current || name in alwaysIgnored || name in SYSTEM_UI) return WindowVerdict.SAME_APP
        // A question from Android can cover an app that has only just started and not shown itself.
        if (name in TRANSIENT) return WindowVerdict.UNSURE
        return when {
            event.isHome || event.isActivity == true -> WindowVerdict.SWITCHED
            neverAnApp(event.className) -> WindowVerdict.SAME_APP
            // An app that is already open often comes back as some view instead of a screen. A chat
            // bubble looks the same, but only apps that may draw over others can show one.
            event.drawsOverlays == false -> WindowVerdict.SWITCHED
            event.drawsOverlays == true -> WindowVerdict.UNSURE
            looksLikeFrameworkClass(event.className) -> WindowVerdict.SAME_APP
            else -> WindowVerdict.SWITCHED
        }
    }

    private fun looksLikeFrameworkClass(className: String?): Boolean =
        className == null || className.startsWith("android.") || className.startsWith("androidx.")

    private fun neverAnApp(className: String?): Boolean =
        className != null && (className.startsWith("android.widget.Toast") || className.startsWith("android.inputmethodservice."))

    companion object {
        /** Always there, and never a reason to look twice. */
        private val SYSTEM_UI = setOf("android", "com.android.systemui")

        /** System parts that only ever appear on top of the app the user is really in. */
        val TRANSIENT = SYSTEM_UI + setOf(
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.google.android.gms",
            "com.google.android.webview",
            "com.google.android.autofill",
            "com.android.credentialmanager",
            "com.android.intentresolver",
            "com.samsung.android.biometrics.app.setting",
        )
    }
}
