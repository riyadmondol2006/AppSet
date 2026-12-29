package com.riyadm.appset.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmallPiecesTest {
    private val policy = ForegroundPolicy(alwaysIgnored = setOf("com.keyboard"))

    private fun front(
        name: String,
        cls: String? = "$name.Main",
        activity: Boolean? = true,
        home: Boolean = false,
        current: String? = "bank",
        overlays: Boolean? = false,
    ) = policy.judge(WindowEvent(name, cls, activity, home, overlays), current)

    private val switched = WindowVerdict.SWITCHED
    private val same = WindowVerdict.SAME_APP
    private val plain = "android.widget.FrameLayout"

    @Test
    fun `a real screen of another app is a switch`() {
        assertEquals(switched, front("mail"))
        assertEquals(switched, front("launcher", cls = plain, activity = false, home = true, overlays = true))
    }

    @Test
    fun `an open app coming back as a plain window is a switch unless it can draw bubbles`() {
        assertEquals(switched, front("settings", cls = plain, activity = false))
        assertEquals(WindowVerdict.UNSURE, front("chat", cls = plain, activity = false, overlays = true))
        assertEquals(switched, front("contacts", cls = "android.view.ViewGroup", activity = false))
    }

    @Test
    fun `keyboards, shades, dialogs and bubbles are not`() {
        assertEquals(same, front("com.keyboard"))
        assertEquals(same, front("com.android.systemui"))
        assertEquals("never a switch, but worth a look at what is underneath", WindowVerdict.UNSURE, front("com.google.android.permissioncontroller"))
        assertEquals(WindowVerdict.UNSURE, front("com.google.android.gms", cls = plain, activity = false))
        assertEquals(same, front("mail", cls = "android.widget.Toast\$TN", activity = false))
        assertEquals(same, front("unknown", cls = plain, activity = null, overlays = null))
        assertEquals(same, front("bank"))
    }

    @Test
    fun `an app Android will not describe still counts when it looks like a screen`() {
        assertEquals(switched, front("hidden.app", activity = null, overlays = null))
    }

    @Test
    fun `accessibility lists survive both spellings`() {
        val value = "a.b/.One:c.d/c.d.Two"
        assertTrue(AccessibilityServices.contains(value, "a.b/a.b.One"))
        assertEquals(value, AccessibilityServices.add(value, "c.d/.Two"))
        assertEquals("$value:e/.F", AccessibilityServices.add(value, "e/.F"))
        assertEquals("e/.F", AccessibilityServices.add(null, "e/.F"))
        assertEquals("e/.F", AccessibilityServices.add("null", "e/.F"))
    }

    @Test
    fun `versions compare by number`() {
        fun v(text: String) = AppVersion.parse(text)!!
        assertTrue(v("v1.0.10") > v("1.0.9"))
        assertTrue(v("1.1") > v("1.0.99"))
        assertEquals(0, v("1.0").compareTo(v("v1.0.0-debug")))
        assertNull(AppVersion.parse("nightly"))
        assertNull(AppVersion.parse("1.99999999999.0"))
    }

    @Test
    fun `backups round trip and drop anything unsafe`() {
        val good = profile("com.bank", rule(Keys.DEVELOPER_OPTIONS, "0", AfterUse.Fixed("1"))).copy(pausedUntil = 5)
        val text = BackupCodec.encode(listOf(good), now = 1)
        val back = (BackupCodec.decode(text) as BackupResult.Ok).backup.profiles.single()
        assertEquals(good.rules.map { it.copy(id = "") }, back.rules.map { it.copy(id = "") })
        assertEquals(0, back.pausedUntil)
        assertEquals(good.packageName, back.packageName)

        val twins = good.copy(rules = listOf(rule(Keys.DEVELOPER_OPTIONS, "0"), rule(Keys.USB_DEBUGGING, "0")).map { it.copy(id = "add") })
        val ids = (BackupCodec.decode(BackupCodec.encode(listOf(twins), 1)) as BackupResult.Ok).backup.profiles.single().rules.map { it.id }
        assertEquals("a file cannot choose ids", 2, (ids - "add").distinct().size)

        val evil = good.copy(rules = good.rules + rule(global("x; reboot"), "1"), launchDelayMillis = 9_999_999)
        val decoded = BackupCodec.decode(BackupCodec.encode(listOf(evil, good.copy(packageName = "../x")), 1)) as BackupResult.Ok
        assertEquals(1, decoded.backup.profiles.single().rules.size)
        assertEquals(Validation.MAX_LAUNCH_DELAY_MILLIS, decoded.backup.profiles.single().launchDelayMillis)
        assertEquals(2, decoded.skipped)

        assertEquals(BackupResult.NotABackup, BackupCodec.decode("not json"))
        assertEquals(BackupResult.NotABackup, BackupCodec.decode("{\"app\":\"other\"}"))
        assertEquals(BackupResult.TooNew, BackupCodec.decode("{\"app\":\"appset\",\"format\":99}"))
    }

    @Test
    fun `settings that could weaken a phone are flagged`() {
        assertTrue(Validation.isSensitive(global("http_proxy")))
        assertTrue(Validation.isSensitive(secure("default_input_method")))
        assertTrue(Validation.isSensitive(Keys.ACCESSIBILITY_SERVICES))
        assertFalse(Validation.isSensitive(system("screen_brightness")))
    }

    @Test
    fun `pauses end by themselves`() {
        val p = profile("a", rule(Keys.DEVELOPER_OPTIONS, "0")).copy(pausedUntil = 100)
        assertFalse(p.isArmed(99))
        assertTrue(p.isArmed(100))
        assertFalse(p.copy(pausedUntil = Pause.UNTIL_RESUMED).isArmed(Long.MAX_VALUE - 1))
        assertFalse(p.copy(automatic = false).isArmed(100))
    }
}
