package com.riyadm.appset.core

import com.riyadm.appset.core.SettingTable.GLOBAL
import com.riyadm.appset.core.SettingTable.SECURE
import com.riyadm.appset.core.SettingTable.SYSTEM

object Keys {
    val DEVELOPER_OPTIONS = SettingKey(GLOBAL, "development_settings_enabled")
    val USB_DEBUGGING = SettingKey(GLOBAL, "adb_enabled")
    val WIRELESS_DEBUGGING = SettingKey(GLOBAL, "adb_wifi_enabled")
    val ACCESSIBILITY_ENABLED = SettingKey(SECURE, "accessibility_enabled")
    val ACCESSIBILITY_SERVICES = SettingKey(SECURE, "enabled_accessibility_services")
    val MEDIA_VOLUME = SettingKey(SettingTable.DEVICE, "media_volume")

    /** Android 17 answers "0" for these no matter what they really are. */
    val HIDDEN_FROM_APPS = setOf(DEVELOPER_OPTIONS, USB_DEBUGGING)

    /**
     * Debugging goes off before the Developer options switch and comes back after it, because the
     * switch is the parent of both. Accessibility needs its service list in place before the flag.
     */
    private val hideOrder = listOf(
        ACCESSIBILITY_SERVICES,
        ACCESSIBILITY_ENABLED,
        WIRELESS_DEBUGGING,
        USB_DEBUGGING,
        DEVELOPER_OPTIONS,
    )

    /** Values that depend on Shizuku come first while hiding, since debugging going off stops it. */
    fun applyRank(key: SettingKey): Int = hideOrder.indexOf(key)

    fun restoreRank(key: SettingKey): Int = when (key) {
        DEVELOPER_OPTIONS -> 0
        USB_DEBUGGING -> 1
        WIRELESS_DEBUGGING -> 2
        ACCESSIBILITY_SERVICES -> 3
        ACCESSIBILITY_ENABLED -> 4
        else -> 5
    }

    /**
     * Brightness, volume, rotation and friends are things people adjust by hand while an app is
     * open. Putting those back mid-use would be a fight with the user, so only Secure and Global
     * values are defended.
     */
    fun isDefended(key: SettingKey): Boolean = key.table == SECURE || key.table == GLOBAL
}

/**
 * Settings that Android's Developer options screen wipes when it is opened while the menu is
 * switched off. They are saved before the menu is hidden and put back if they get wiped.
 */
object DeveloperOptions {
    val guardedKeys: List<SettingKey> = buildList {
        listOf(
            "window_animation_scale",
            "transition_animation_scale",
            "animator_duration_scale",
            "stay_on_while_plugged_in",
            "always_finish_activities",
            "debug_app",
            "wait_for_debugger",
            "adb_enabled",
            "adb_wifi_enabled",
            "adb_allowed_connection_time",
            "overlay_display_devices",
            "force_resizable_activities",
            "enable_freeform_support",
            "enable_non_resizable_multi_window",
            "force_desktop_mode_on_external_displays",
            "debug.force_rtl",
            "debug_view_attributes",
            "enable_gpu_debug_layers",
            "gpu_debug_app",
            "gpu_debug_layers",
            "force_allow_on_external",
            "mobile_data_always_on",
            "tether_offload_disabled",
            "wifi_display_certification_on",
            "enable_gnss_raw_meas_full_tracking",
            "ota_disable_automatic_update",
            "show_notification_channel_warnings",
            "cached_apps_freezer",
            "art_verifier_verify_debuggable",
            "verifier_verify_adb_installs",
            "disable_screen_share_protections_for_apps_and_notifications",
        ).forEach { add(SettingKey(GLOBAL, it)) }
        listOf(
            "anr_show_background",
            "bugreport_in_power_menu",
            "show_first_crash_dialog_dev_option",
            "accessibility_display_daltonizer",
            "accessibility_display_daltonizer_enabled",
            "usb_audio_automatic_routing_disabled",
            "stylus_handwriting_enabled",
            "secure_overlay_settings",
        ).forEach { add(SettingKey(SECURE, it)) }
        listOf(
            "show_touches",
            "pointer_location",
            "show_key_presses",
        ).forEach { add(SettingKey(SYSTEM, it)) }
    }

    /**
     * Debugging can legitimately drop on its own, for example when Wi-Fi goes away, so it is only
     * put back once at the end instead of being defended the whole time.
     */
    val repairedOnlyAtTheEnd: Set<SettingKey> = setOf(Keys.USB_DEBUGGING, Keys.WIRELESS_DEBUGGING)

    /**
     * These also have a place in the normal settings, where people change them at any time. They are
     * only put back when there is proof of a wipe.
     */
    val alsoChangedByHand: Set<SettingKey> = setOf(
        SettingKey(GLOBAL, "window_animation_scale"),
        SettingKey(GLOBAL, "transition_animation_scale"),
        SettingKey(GLOBAL, "animator_duration_scale"),
        SettingKey(SECURE, "accessibility_display_daltonizer"),
        SettingKey(SECURE, "accessibility_display_daltonizer_enabled"),
        SettingKey(SECURE, "stylus_handwriting_enabled"),
        SettingKey(SECURE, "bugreport_in_power_menu"),
        Keys.USB_DEBUGGING,
        Keys.WIRELESS_DEBUGGING,
    )

    /**
     * Options that mean exactly the same when they are absent as when they are "0". AppSet removes
     * them while the menu is hidden. A wipe writes "0" into every one of them, which nothing else
     * does, so finding one again is proof that Android has just reset the Developer options.
     */
    val tripwires: List<SettingKey> = listOf(
        SettingKey(GLOBAL, "enable_gpu_debug_layers"),
        SettingKey(GLOBAL, "debug_view_attributes"),
        SettingKey(GLOBAL, "force_allow_on_external"),
        SettingKey(GLOBAL, "show_notification_channel_warnings"),
    )

    /** How long to wait before double-checking, since Android resets the options in the background. */
    val recheckDelaysMillis: List<Long> = listOf(1_000, 3_000, 7_000)

    const val GUARD_AFTER_RESTORE_MILLIS = 15_000L

    /**
     * Android wipes one option after the other, which takes seconds on a slow phone. Everything that
     * changes this soon after the first sign of a wipe is part of it.
     */
    const val WIPE_DURATION_MILLIS = 12_000L

    /** Without a tripwire, this many changes at once count as a wipe. */
    const val WIPE_THRESHOLD = 6

    const val MAX_SNAPSHOTS = 5
}
