package com.riyadm.appset.ui

import android.content.Context
import android.os.Build
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.InvertColors
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.ui.graphics.vector.ImageVector
import com.riyadm.appset.R
import com.riyadm.appset.core.AccessibilityServices
import com.riyadm.appset.core.AfterUse
import com.riyadm.appset.core.Keys
import com.riyadm.appset.core.Rule
import com.riyadm.appset.core.SettingKey
import com.riyadm.appset.core.SettingTable.GLOBAL
import com.riyadm.appset.core.SettingTable.SECURE
import com.riyadm.appset.core.SettingTable.SYSTEM
import java.util.UUID
import kotlin.math.roundToInt

data class ValueOption(
    val value: String,
    @param:StringRes val label: Int = 0,
    val argument: String? = null,
    /** Used instead of [label] for amounts, together with [count]. */
    @param:PluralsRes val plural: Int = 0,
    val count: Int = 0,
)

sealed interface ValueKind {
    data class Choice(val options: List<ValueOption>) : ValueKind
    data class Slider(val min: Int, val max: Int) : ValueKind
    data object Services : ValueKind
    data object Text : ValueKind
}

enum class CatalogGroup(@param:StringRes val title: Int) {
    PRIVACY(R.string.group_privacy),
    DISPLAY(R.string.group_display),
    SOUND(R.string.group_sound),
    NETWORK(R.string.group_network),
    MOTION(R.string.group_motion),
}

data class CatalogItem(
    val key: SettingKey,
    @param:StringRes val title: Int,
    val group: CatalogGroup,
    val kind: ValueKind,
    val default: String,
    val needsShizuku: Boolean = false,
    val minSdk: Int = 0,
    /** Only shown as part of something bigger. */
    val hidden: Boolean = false,
)

data class Preset(
    val id: String,
    @param:StringRes val title: Int,
    @param:StringRes val about: Int,
    val icon: ImageVector,
    val values: List<Pair<SettingKey, String>>,
    @param:StringRes val warning: Int? = null,
)

/** Settings AppSet knows by name. Everything else can still be entered by hand. */
object Catalog {
    private fun system(name: String) = SettingKey(SYSTEM, name)
    private fun secure(name: String) = SettingKey(SECURE, name)
    private fun global(name: String) = SettingKey(GLOBAL, name)

    private val onOff = ValueKind.Choice(listOf(ValueOption("0", R.string.off), ValueOption("1", R.string.on)))

    private fun animation() = ValueKind.Choice(
        listOf(ValueOption("0", R.string.off)) + listOf("0.5", "1", "1.5", "2").map { ValueOption(it, R.string.value_times, it) },
    )

    private fun refreshRates() = ValueKind.Choice(listOf("60", "90", "120", "144").map { ValueOption(it, R.string.value_hz, it) })

    private val timeout = system("screen_off_timeout")
    private val brightnessMode = system("screen_brightness_mode")
    private val brightness = system("screen_brightness")
    private val autoRotate = system("accelerometer_rotation")
    private val rotation = system("user_rotation")
    private val nightLight = secure("night_display_activated")
    private val grayscale = secure("accessibility_display_daltonizer_enabled")
    private val grayscaleMode = secure("accessibility_display_daltonizer")
    private val headsUp = global("heads_up_notifications_enabled")

    val items: List<CatalogItem> = listOf(
        CatalogItem(Keys.DEVELOPER_OPTIONS, R.string.catalog_developer_options, CatalogGroup.PRIVACY, onOff, "0"),
        CatalogItem(Keys.USB_DEBUGGING, R.string.catalog_usb_debugging, CatalogGroup.PRIVACY, onOff, "0"),
        CatalogItem(Keys.WIRELESS_DEBUGGING, R.string.catalog_wireless_debugging, CatalogGroup.PRIVACY, onOff, "0", minSdk = 30),
        CatalogItem(Keys.ACCESSIBILITY_SERVICES, R.string.catalog_accessibility_services, CatalogGroup.PRIVACY, ValueKind.Services, ""),
        CatalogItem(Keys.ACCESSIBILITY_ENABLED, R.string.catalog_accessibility, CatalogGroup.PRIVACY, onOff, "0", hidden = true),

        CatalogItem(
            timeout, R.string.catalog_timeout, CatalogGroup.DISPLAY,
            ValueKind.Choice(
                listOf(
                    ValueOption("15000", plural = R.plurals.seconds, count = 15),
                    ValueOption("30000", plural = R.plurals.seconds, count = 30),
                    ValueOption("60000", plural = R.plurals.minutes, count = 1),
                    ValueOption("120000", plural = R.plurals.minutes, count = 2),
                    ValueOption("300000", plural = R.plurals.minutes, count = 5),
                    ValueOption("600000", plural = R.plurals.minutes, count = 10),
                    ValueOption("1800000", plural = R.plurals.minutes, count = 30),
                ),
            ),
            "600000",
        ),
        CatalogItem(brightness, R.string.catalog_brightness, CatalogGroup.DISPLAY, ValueKind.Slider(1, 255), "200"),
        CatalogItem(brightnessMode, R.string.catalog_adaptive_brightness, CatalogGroup.DISPLAY, onOff, "0"),
        CatalogItem(autoRotate, R.string.catalog_auto_rotate, CatalogGroup.DISPLAY, onOff, "1"),
        CatalogItem(
            rotation, R.string.catalog_rotation, CatalogGroup.DISPLAY,
            ValueKind.Choice(
                listOf(
                    ValueOption("0", R.string.value_portrait),
                    ValueOption("1", R.string.value_landscape_left),
                    ValueOption("2", R.string.value_upside_down),
                    ValueOption("3", R.string.value_landscape_right),
                ),
            ),
            "0",
        ),
        CatalogItem(
            system("font_scale"), R.string.catalog_font_scale, CatalogGroup.DISPLAY,
            ValueKind.Choice(listOf("0.85", "1.0", "1.15", "1.3", "1.5").map { ValueOption(it, R.string.value_times, it) }), "1.15",
        ),
        CatalogItem(nightLight, R.string.catalog_night_light, CatalogGroup.DISPLAY, onOff, "1"),
        CatalogItem(secure("reduce_bright_colors_activated"), R.string.catalog_extra_dim, CatalogGroup.DISPLAY, onOff, "1", minSdk = 31),
        CatalogItem(grayscale, R.string.catalog_grayscale, CatalogGroup.DISPLAY, onOff, "1"),
        CatalogItem(
            grayscaleMode, R.string.catalog_grayscale_mode, CatalogGroup.DISPLAY,
            ValueKind.Choice(listOf(ValueOption("0", R.string.value_grayscale))), "0", hidden = true,
        ),
        CatalogItem(secure("accessibility_display_inversion_enabled"), R.string.catalog_inversion, CatalogGroup.DISPLAY, onOff, "1"),
        CatalogItem(system("peak_refresh_rate"), R.string.catalog_peak_refresh, CatalogGroup.DISPLAY, refreshRates(), "120", needsShizuku = true),
        CatalogItem(system("min_refresh_rate"), R.string.catalog_min_refresh, CatalogGroup.DISPLAY, refreshRates(), "120", needsShizuku = true),
        CatalogItem(
            global("stay_on_while_plugged_in"), R.string.catalog_stay_awake, CatalogGroup.DISPLAY,
            ValueKind.Choice(listOf(ValueOption("0", R.string.off), ValueOption("7", R.string.on))), "7",
        ),

        CatalogItem(Keys.MEDIA_VOLUME, R.string.catalog_media_volume, CatalogGroup.SOUND, ValueKind.Slider(0, 100), "50"),
        CatalogItem(headsUp, R.string.catalog_heads_up, CatalogGroup.SOUND, onOff, "0"),
        CatalogItem(system("sound_effects_enabled"), R.string.catalog_touch_sounds, CatalogGroup.SOUND, onOff, "0"),
        CatalogItem(system("haptic_feedback_enabled"), R.string.catalog_haptics, CatalogGroup.SOUND, onOff, "0"),

        CatalogItem(
            global("private_dns_mode"), R.string.catalog_private_dns, CatalogGroup.NETWORK,
            ValueKind.Choice(
                listOf(
                    ValueOption("off", R.string.off),
                    ValueOption("opportunistic", R.string.value_dns_automatic),
                    ValueOption("hostname", R.string.value_dns_host),
                ),
            ),
            "off", minSdk = 28,
        ),
        CatalogItem(global("private_dns_specifier"), R.string.catalog_private_dns_host, CatalogGroup.NETWORK, ValueKind.Text, "dns.google", minSdk = 28),
        CatalogItem(
            secure("location_mode"), R.string.catalog_location, CatalogGroup.NETWORK,
            ValueKind.Choice(listOf(ValueOption("0", R.string.off), ValueOption("3", R.string.on))), "0",
        ),

        CatalogItem(global("window_animation_scale"), R.string.catalog_window_animation, CatalogGroup.MOTION, animation(), "0.5"),
        CatalogItem(global("transition_animation_scale"), R.string.catalog_transition_animation, CatalogGroup.MOTION, animation(), "0.5"),
        CatalogItem(global("animator_duration_scale"), R.string.catalog_animator_duration, CatalogGroup.MOTION, animation(), "0.5"),
    ).filter { Build.VERSION.SDK_INT >= it.minSdk }

    val presets: List<Preset> = listOf(
        Preset(
            "banking", R.string.preset_banking, R.string.preset_banking_about, Icons.Rounded.AccountBalance,
            listOf(Keys.USB_DEBUGGING to "0", Keys.WIRELESS_DEBUGGING to "0", Keys.DEVELOPER_OPTIONS to "0"),
            R.string.preset_banking_warning,
        ),
        Preset(
            "developer", R.string.preset_developer, R.string.preset_developer_about, Icons.Rounded.Code,
            listOf(Keys.DEVELOPER_OPTIONS to "0"),
        ),
        Preset(
            "accessibility", R.string.preset_accessibility, R.string.preset_accessibility_about, Icons.Rounded.AccessibilityNew,
            listOf(Keys.ACCESSIBILITY_SERVICES to "", Keys.ACCESSIBILITY_ENABLED to "0"),
            R.string.preset_accessibility_warning,
        ),
        Preset(
            "video", R.string.preset_video, R.string.preset_video_about, Icons.Rounded.Movie,
            listOf(timeout to "1800000", autoRotate to "1"),
        ),
        Preset(
            "gaming", R.string.preset_gaming, R.string.preset_gaming_about, Icons.Rounded.SportsEsports,
            listOf(headsUp to "0", brightnessMode to "0"),
        ),
        @Suppress("DEPRECATION")
        Preset(
            "reading", R.string.preset_reading, R.string.preset_reading_about, Icons.Rounded.MenuBook,
            listOf(timeout to "600000", autoRotate to "0", rotation to "0", nightLight to "1"),
        ),
        Preset(
            "focus", R.string.preset_focus, R.string.preset_focus_about, Icons.Rounded.InvertColors,
            listOf(grayscale to "1", grayscaleMode to "0"),
        ),
    )

    private val byKey = items.associateBy(CatalogItem::key)

    fun find(key: SettingKey): CatalogItem? = byKey[key]

    fun titleOf(context: Context, key: SettingKey): String = find(key)?.let { context.getString(it.title) } ?: key.name

    fun label(context: Context, option: ValueOption): String = when {
        option.plural != 0 -> context.resources.getQuantityString(option.plural, option.count, option.count)
        option.argument != null -> context.getString(option.label, option.argument)
        else -> context.getString(option.label)
    }

    /** Turns a raw value into words where AppSet knows what it means. */
    fun describe(context: Context, key: SettingKey, value: String?): String {
        if (value == null) return context.getString(R.string.no_value)
        return when (val kind = find(key)?.kind) {
            is ValueKind.Choice -> kind.options.firstOrNull { sameNumber(it.value, value) }?.let { label(context, it) } ?: value
            is ValueKind.Slider -> value.toFloatOrNull()?.let {
                context.getString(R.string.percent, ((it - kind.min) / (kind.max - kind.min) * 100).roundToInt().coerceIn(0, 100))
            } ?: value
            ValueKind.Services -> AccessibilityServices.parse(value).size.let {
                if (it == 0) context.getString(R.string.services_all_off) else context.resources.getQuantityString(R.plurals.services_kept, it, it)
            }
            else -> value.ifEmpty { context.getString(R.string.empty_value) }
        }
    }

    private fun sameNumber(a: String, b: String): Boolean =
        a == b || (a.toDoubleOrNull() != null && a.toDoubleOrNull() == b.toDoubleOrNull())

    fun rule(context: Context, key: SettingKey, value: String, after: AfterUse = AfterUse.Original): Rule =
        Rule(id = UUID.randomUUID().toString(), key = key, label = titleOf(context, key), value = value, after = after)

    /** Settings that only make sense together with [rule], left out when the app already has them. */
    fun companions(context: Context, rule: Rule, existing: Set<SettingKey>): List<Rule> = when (rule.key) {
        grayscale -> listOf(grayscaleMode to "0")
        brightness -> listOf(brightnessMode to "0")
        rotation -> listOf(autoRotate to "0")
        Keys.ACCESSIBILITY_SERVICES -> if (rule.value.isEmpty()) listOf(Keys.ACCESSIBILITY_ENABLED to "0") else emptyList()
        global("private_dns_mode") -> if (rule.value == "hostname") listOf(global("private_dns_specifier") to "dns.google") else emptyList()
        else -> emptyList()
    }.filter { it.first !in existing }.map { (key, value) -> rule(context, key, value) }

    fun rules(context: Context, preset: Preset): List<Rule> =
        preset.values.filter { find(it.first) != null }.map { (key, value) -> rule(context, key, value) }
}
