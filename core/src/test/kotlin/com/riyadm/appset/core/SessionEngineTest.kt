package com.riyadm.appset.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionEngineTest {
    private val dev = Keys.DEVELOPER_OPTIONS
    private val adb = Keys.USB_DEBUGGING
    private val wifiAdb = Keys.WIRELESS_DEBUGGING
    private val scale = global("window_animation_scale")
    private val brightness = system("screen_brightness")

    private var time = 1_000L
    private val store = FakeStore()
    private fun engine(device: FakeDevice, assumed: suspend (SettingKey) -> String? = { null }) =
        SessionEngine(device, store, assumed) { time }

    private fun banking(name: String) = profile(name, rule(dev, "0"), rule(adb, "0"), rule(wifiAdb, "0"))

    @Test
    fun `applies a profile and puts the real originals back`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1", wifiAdb to "0")
        val engine = engine(device)

        assertTrue(engine.apply(banking("bank"), Trigger.AUTOMATIC).succeeded)
        assertEquals("0", device.values[dev])
        assertEquals("0", device.values[adb])

        engine.release("bank")
        assertEquals("1", device.values[dev])
        assertEquals("1", device.values[adb])
        assertEquals("wireless debugging was off before and must stay off", "0", device.values[wifiAdb])
        assertTrue(store.ledger.isIdle)
    }

    @Test
    fun `switched off rules are never written or restored`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0"), rule(adb, "0", enabled = false)), Trigger.LAUNCHED)
        engine.release("bank")
        assertTrue(device.log.none { it.first == adb })
    }

    @Test
    fun `a profile with nothing switched on does nothing`() = runTest {
        val device = FakeDevice(dev to "1")
        val report = engine(device).apply(profile("bank", rule(dev, "0", enabled = false)), Trigger.LAUNCHED)
        assertTrue(report.empty)
        assertTrue(store.ledger.isIdle)
        assertEquals(0, store.saves)
    }

    @Test
    fun `originals are on disk before the first write`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1", wifiAdb to "0")
        val engine = engine(device)
        device.beforeWrite = { key ->
            assertEquals("1", store.ledger.held(dev)?.original)
            assertTrue(store.ledger.held(key) != null)
        }
        engine.apply(banking("bank"), Trigger.AUTOMATIC)
    }

    @Test
    fun `hides debugging before the menu and brings the menu back first`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1", wifiAdb to "1", brightness to "100")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0"), rule(adb, "0"), rule(wifiAdb, "0"), rule(brightness, "200")), Trigger.AUTOMATIC)
        assertEquals(listOf(brightness, wifiAdb, adb, dev), device.log.map { it.first })
        device.log.clear()
        engine.release("bank")
        assertEquals(listOf(dev, adb, wifiAdb, brightness), device.log.map { it.first })
    }

    @Test
    fun `handing over between two apps never flickers a shared setting`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1", wifiAdb to "0")
        val engine = engine(device)
        engine.apply(banking("a"), Trigger.AUTOMATIC)
        device.log.clear()
        engine.apply(profile("b", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("a")
        assertTrue(device.log.none { it.first == dev })
        assertEquals("1", device.values[adb])
        assertEquals("0", device.values[dev])
        engine.release("b")
        assertEquals("1", device.values[dev])
    }

    @Test
    fun `the newest app wins a disagreement and the original survives`() = runTest {
        val device = FakeDevice(brightness to "100")
        val engine = engine(device)
        engine.apply(profile("a", rule(brightness, "10")), Trigger.AUTOMATIC)
        engine.apply(profile("b", rule(brightness, "250")), Trigger.AUTOMATIC)
        assertEquals("250", device.values[brightness])
        engine.release("b")
        assertEquals("10", device.values[brightness])
        engine.release("a")
        assertEquals("100", device.values[brightness])
    }

    @Test
    fun `applying twice does not record the changed value as the original`() = runTest {
        val device = FakeDevice(dev to "1")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        // Same thing after a crash and restart.
        engine(device).apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("bank")
        assertEquals("1", device.values[dev])
    }

    @Test
    fun `a key that did not exist is removed again`() = runTest {
        val key = global("heads_up_notifications_enabled")
        val device = FakeDevice()
        val engine = engine(device)
        engine.apply(profile("game", rule(key, "0")), Trigger.AUTOMATIC)
        engine.release("game")
        assertFalse(key in device.values)
    }

    @Test
    fun `a fixed value is used instead of the original when asked for`() = runTest {
        val device = FakeDevice(brightness to "100")
        val engine = engine(device)
        engine.apply(profile("a", rule(brightness, "255", AfterUse.Fixed("40"))), Trigger.AUTOMATIC)
        engine.release("a")
        assertEquals("40", device.values[brightness])
    }

    @Test
    fun `one refused setting is reported and does not block the others`() = runTest {
        val refresh = system("peak_refresh_rate")
        val device = FakeDevice(dev to "1", refresh to "60").apply { rejected += refresh }
        val engine = engine(device)
        val report = engine.apply(profile("bank", rule(refresh, "120"), rule(dev, "0")), Trigger.AUTOMATIC)
        assertEquals(listOf(refresh), report.problems.map { it.key })
        assertEquals("0", device.values[dev])
        assertNull(store.ledger.held(refresh))
        assertTrue(engine.release("bank").problems.isEmpty())
    }

    @Test
    fun `a session that changed nothing is not kept`() = runTest {
        val device = FakeDevice(dev to "1").apply { rejected += dev }
        val report = engine(device).apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        assertFalse(report.succeeded)
        assertTrue(store.ledger.isIdle)
        assertFalse(store.ledger.guarding)
    }

    @Test
    fun `a failed restore is remembered and can be retried`() = runTest {
        val device = FakeDevice(dev to "1")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        device.rejected += dev
        assertEquals(1, engine.release("bank").restoreProblems.size)
        assertTrue(store.ledger.held(dev)?.stuck != null)
        assertTrue(store.ledger.sessions.isEmpty())

        device.rejected -= dev
        engine.settle()
        assertEquals("1", device.values[dev])
        assertTrue(store.ledger.isIdle)
    }

    @Test
    fun `reapplying an app with a stuck setting takes it over again`() = runTest {
        val device = FakeDevice(dev to "1")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        device.rejected += dev
        engine.release("bank")
        device.rejected -= dev
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        assertNull(store.ledger.held(dev)?.stuck)
        engine.release("bank")
        assertEquals("1", device.values[dev])
    }

    @Test
    fun `editing the profile while it runs updates only what changed`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1", brightness to "100")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0"), rule(adb, "0")), Trigger.AUTOMATIC)
        device.log.clear()
        engine.apply(profile("bank", rule(dev, "0"), rule(brightness, "5")), Trigger.AUTOMATIC)
        assertEquals(listOf(brightness to "5", adb to "1"), device.log)
        engine.release("bank")
        assertEquals("100", device.values[brightness])
    }

    @Test
    fun `an outside change is repaired for protective settings only`() = runTest {
        val device = FakeDevice(dev to "1", brightness to "100")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0"), rule(brightness, "200")), Trigger.AUTOMATIC)

        device.values[dev] = "1"
        assertEquals(listOf(dev), engine.onOutsideChanges(setOf(dev)).repaired)
        assertEquals("0", device.values[dev])

        device.values[brightness] = "30"
        assertTrue(engine.onOutsideChanges(setOf(brightness)).repaired.isEmpty())
        assertEquals("the user moved the slider, leave it", "30", device.values[brightness])
    }

    @Test
    fun `gives up on a setting that keeps being changed`() = runTest {
        val device = FakeDevice(adb to "1")
        val engine = engine(device)
        engine.apply(profile("bank", rule(adb, "0")), Trigger.AUTOMATIC)
        val repairs = (1..20).count {
            device.values[adb] = "1"
            engine.onOutsideChanges(setOf(adb)).repaired.isNotEmpty()
        }
        assertEquals(SessionEngine.MAX_REPAIRS_PER_WINDOW, repairs)

        time += SessionEngine.REPAIR_WINDOW_MILLIS + 1
        assertEquals(listOf(adb), engine.onOutsideChanges(setOf(adb)).repaired)
    }

    // --- Developer options -------------------------------------------------------------------

    @Test
    fun `developer options wiped while hidden come back on restore`() = runTest {
        val stay = global("stay_on_while_plugged_in")
        val device = FakeDevice(dev to "1", adb to "1", scale to "0.5", stay to "7")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)

        device.androidWipesDeveloperOptions()
        val report = engine.release("bank")

        assertEquals("1", device.values[dev])
        assertEquals("0.5", device.values[scale])
        assertEquals("7", device.values[stay])
        assertEquals("1", device.values[adb])
        assertTrue(scale in report.repaired)
    }

    @Test
    fun `a wipe is undone live while the app is still open`() = runTest {
        val device = FakeDevice(dev to "1", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        assertTrue(scale in engine.watchedKeys(store.ledger))
        device.androidWipesDeveloperOptions()
        val report = engine.onOutsideChanges(setOf(scale))
        assertTrue(report.wiped)
        assertTrue(scale in report.repaired)
        assertEquals("0.5", device.values[scale])
        assertEquals("the menu stays hidden for the app", "0", device.values[dev])
    }

    @Test
    fun `a wipe that finishes after the restore is caught by the later checks`() = runTest {
        val device = FakeDevice(dev to "1", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("bank")
        device.androidWipesDeveloperOptions()

        time += 1_000
        engine.checkDeveloperOptions(last = false)
        assertEquals("1", device.values[dev])
        assertEquals("0.5", device.values[scale])

        time += 2_000
        engine.checkDeveloperOptions(last = true)
        assertFalse(store.ledger.guarding)
    }

    @Test
    fun `changes the user makes later are left alone`() = runTest {
        val device = FakeDevice(dev to "1", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("bank")
        engine.checkDeveloperOptions(last = true)
        device.values[scale] = "2.0"
        engine.onOutsideChanges(setOf(scale))
        engine.checkDeveloperOptions(last = true)
        assertEquals("2.0", device.values[scale])
    }

    @Test
    fun `one option changed by hand right after leaving is respected`() = runTest {
        val device = FakeDevice(dev to "1", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("bank")
        device.values[scale] = "0"
        engine.onOutsideChanges(setOf(scale))
        engine.checkDeveloperOptions(last = true)
        assertEquals("0", device.values[scale])
    }

    @Test
    fun `values Android protects do not raise a warning when they only went back to default`() = runTest {
        val touches = system("show_touches")
        val device = FakeDevice(dev to "1", scale to "0.5").apply { rejected += touches }
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        device.androidWipesDeveloperOptions()
        device.values[touches] = "0"
        assertTrue(engine.release("bank").restoreProblems.isEmpty())
    }

    @Test
    fun `an option changed elsewhere while the menu is hidden is respected`() = runTest {
        val colors = secure("accessibility_display_daltonizer_enabled")
        val transition = global("transition_animation_scale")
        val animator = global("animator_duration_scale")
        val device = FakeDevice(dev to "1", scale to "1", transition to "1", animator to "1")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        // Color correction and "Remove animations" live in the accessibility settings.
        device.values[colors] = "1"
        listOf(scale, transition, animator).forEach { device.values[it] = "0" }
        assertFalse(engine.onOutsideChanges(setOf(colors, scale)).wiped)
        engine.release("bank")
        engine.checkDeveloperOptions(last = true)
        assertEquals("1", device.values[colors])
        assertEquals("0", device.values[animator])
    }

    @Test
    fun `an option reset by its quick settings tile comes back`() = runTest {
        val bounds = global("always_finish_activities")
        val device = FakeDevice(dev to "1", bounds to "1")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        device.values[bounds] = "0"
        assertEquals(listOf(bounds), engine.onOutsideChanges(setOf(bounds)).repaired)
    }

    @Test
    fun `a wipe is recognised even when it only cost one option`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1")
        val engine = engine(device)
        // From an earlier wipe everything is already at "0" or "1.0".
        device.androidWipesDeveloperOptions()
        device.values[dev] = "1"
        device.values[adb] = "1"
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("bank")
        device.androidWipesDeveloperOptions()
        time += 1_000
        assertTrue(engine.checkDeveloperOptions(last = false).wiped)
        assertEquals("1", device.values[adb])
        assertEquals("1", device.values[dev])
    }

    @Test
    fun `debugging lost to a wipe while hidden comes back at the end`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        device.androidWipesDeveloperOptions()
        engine.onOutsideChanges(engine.watchedKeys(store.ledger))
        assertEquals("not while the app is still open", "0", device.values[adb])
        engine.release("bank")
        assertEquals("1", device.values[adb])
        assertEquals("0.5", device.values[scale])
    }

    @Test
    fun `a slow wipe is undone to the end, across the restore`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1", scale to "0.5", global("stay_on_while_plugged_in") to "7")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        // Android starts with the tripwires and only reaches the animation scales seconds later.
        val order = DeveloperOptions.tripwires + (DeveloperOptions.guardedKeys - DeveloperOptions.tripwires.toSet()).reversed()
        order.chunked(8).forEachIndexed { index, part ->
            device.androidWipesDeveloperOptions(part)
            time += 700
            engine.onOutsideChanges(part.toSet())
            if (index == 0) engine.release("bank")
        }
        for (last in listOf(false, true)) {
            time += 1_000
            engine.checkDeveloperOptions(last)
        }
        assertEquals("0.5", device.values[scale])
        assertEquals("7", device.values[global("stay_on_while_plugged_in")])
        assertEquals("1", device.values[adb])
        assertEquals("1", device.values[dev])
    }

    @Test
    fun `an old wipe does not claim a change made much later`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        device.androidWipesDeveloperOptions()
        engine.onOutsideChanges(setOf(scale))
        time += 3_600_000
        device.values[scale] = "0"
        assertTrue(engine.onOutsideChanges(setOf(scale)).didNothing)
        engine.release("bank")
        assertEquals("0", device.values[scale])
        assertEquals("the wipe still cost debugging, which comes back now", "1", device.values[adb])
    }

    @Test
    fun `tripwires leave no trace`() = runTest {
        val wire = DeveloperOptions.tripwires.first()
        val used = DeveloperOptions.tripwires.last()
        val device = FakeDevice(dev to "1", wire to "0", used to "1")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        assertFalse(wire in device.values)
        assertEquals("an option the user switched on is never touched", "1", device.values[used])
        engine.release("bank")
        engine.checkDeveloperOptions(last = true)
        assertEquals("0", device.values[wire])
        assertEquals("1", device.values[used])
    }

    @Test
    fun `an app that forces the menu on does not prevent the snapshot`() = runTest {
        val device = FakeDevice(dev to "1", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("tester", rule(dev, "1")), Trigger.AUTOMATIC)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        assertTrue(store.ledger.guarding)
        device.androidWipesDeveloperOptions()
        engine.releaseAll()
        assertEquals("0.5", device.values[scale])
    }

    @Test
    fun `an overdue check after a crash does not undo newer changes`() = runTest {
        val device = FakeDevice(dev to "1", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("bank")
        // The process dies here and only comes back the next day.
        time += 86_400_000
        device.values[scale] = "2.0"
        engine(device).checkDeveloperOptions(last = true)
        assertEquals("2.0", device.values[scale])
        assertFalse(store.ledger.guarding)
    }

    @Test
    fun `hiding again right after a wipe keeps the good copy`() = runTest {
        val device = FakeDevice(dev to "1", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("bank")
        device.androidWipesDeveloperOptions()
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("bank")
        assertEquals("0.5", device.values[scale])
        assertEquals("the wipe switched the menu off, but it was on before", "1", device.values[dev])
    }

    @Test
    fun `a snapshot notes the user's value, not one AppSet is holding`() = runTest {
        val device = FakeDevice(dev to "1", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("game", rule(scale, "0")), Trigger.LAUNCHED)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("game")
        assertEquals("0.5", device.values[scale])
        engine.release("bank")
        engine.checkDeveloperOptions(last = true)
        assertEquals("0.5", device.values[scale])
    }

    @Test
    fun `a fixed after-use value is not undone by the developer options check`() = runTest {
        val device = FakeDevice(dev to "1", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0"), rule(scale, "0", AfterUse.Fixed("1.5"))), Trigger.AUTOMATIC)
        engine.release("bank")
        engine.checkDeveloperOptions(last = true)
        assertEquals("1.5", device.values[scale])
    }

    @Test
    fun `no snapshot is taken when the menu is already off`() = runTest {
        val device = FakeDevice(dev to "0", scale to "0.5")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        assertFalse(store.ledger.guarding)
        engine.release("bank")
        assertEquals("the menu was off before and stays off", "0", device.values[dev])
        assertNull(engine.snapshotDeveloperOptions())
    }

    @Test
    fun `keeps the five latest different snapshots`() = runTest {
        val device = FakeDevice(dev to "1", scale to "0")
        val engine = engine(device)
        repeat(8) {
            device.values[scale] = "$it"
            engine.snapshotDeveloperOptions()
            engine.snapshotDeveloperOptions()
        }
        val saved = store.ledger.developerSnapshots.map { snapshot -> snapshot.values.first { it.key == scale }.value }
        assertEquals(listOf("7", "6", "5", "4", "3"), saved)
    }

    @Test
    fun `a saved snapshot can be put back by hand`() = runTest {
        val device = FakeDevice(dev to "1", scale to "0.5")
        val engine = engine(device)
        val snapshot = engine.snapshotDeveloperOptions()!!
        device.androidWipesDeveloperOptions()
        assertTrue(scale in engine.restoreDeveloperOptions(snapshot).restored)
        assertEquals("0.5", device.values[scale])
    }

    // --- When things go wrong ---------------------------------------------------------------

    @Test
    fun `dying between the save and the restore loses nothing`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0"), rule(adb, "0")), Trigger.AUTOMATIC)
        // The process is killed at the first write of the restore.
        device.beforeWrite = { throw IllegalStateException("killed") }
        assertTrue(runCatching { engine.release("bank") }.isFailure)
        device.beforeWrite = {}
        assertTrue(store.ledger.sessions.isEmpty())
        assertTrue(store.ledger.isUnsettled)

        val next = engine(device)
        next.settle()
        assertEquals("1", device.values[dev])
        assertEquals("1", device.values[adb])
        assertTrue(store.ledger.isIdle)
    }

    @Test
    fun `values waiting to go back are not defended`() = runTest {
        val device = FakeDevice(dev to "1")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        device.beforeWrite = { throw IllegalStateException("killed") }
        assertTrue(runCatching { engine.release("bank") }.isFailure)
        device.beforeWrite = {}
        device.values[dev] = "1"
        assertTrue(engine(device).onOutsideChanges(setOf(dev)).didNothing)
    }

    @Test
    fun `a full disk blocks changes but never a restore`() = runTest {
        val device = FakeDevice(dev to "1", brightness to "100")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        store.full = true
        val report = engine.apply(profile("video", rule(brightness, "255")), Trigger.AUTOMATIC)
        assertEquals(Problem.NOT_SAVED, report.problems.single().problem)
        assertEquals("100", device.values[brightness])
        engine.release("bank")
        assertEquals("1", device.values[dev])
    }

    @Test
    fun `a write that arrived but was reported as failed is still undone`() = runTest {
        val device = FakeDevice(brightness to "100")
        val flaky = object : SettingsGateway by device {
            override suspend fun write(key: SettingKey, value: String?): WriteResult {
                device.write(key, value)
                return if (value == "255") WriteResult.Failed(Problem.REJECTED, "timed out") else WriteResult.Ok
            }
        }
        val engine = SessionEngine(flaky, store) { time }
        assertTrue(engine.apply(profile("video", rule(brightness, "255")), Trigger.AUTOMATIC).succeeded)
        engine.release("video")
        assertEquals("100", device.values[brightness])
    }

    @Test
    fun `another app's stuck setting is not blamed on this one`() = runTest {
        val device = FakeDevice(dev to "1", brightness to "100")
        val engine = engine(device)
        engine.apply(profile("a", rule(brightness, "1")), Trigger.AUTOMATIC)
        device.rejected += brightness
        engine.release("a")
        val report = engine.apply(profile("b", rule(dev, "0")), Trigger.LAUNCHED)
        assertTrue(report.succeeded)
        assertEquals(1, report.restoreProblems.size)
    }

    @Test
    fun `opening again rewrites what was changed by hand, coming back does not`() = runTest {
        val device = FakeDevice(brightness to "100")
        val engine = engine(device)
        val video = profile("video", rule(brightness, "255"))
        engine.apply(video, Trigger.AUTOMATIC)
        device.values[brightness] = "30"
        engine.apply(video, Trigger.AUTOMATIC)
        assertEquals("30", device.values[brightness])
        engine.apply(video, Trigger.LAUNCHED, reassert = true)
        assertEquals("255", device.values[brightness])
    }

    @Test
    fun `a manual session stays manual when the app comes to the front`() = runTest {
        val device = FakeDevice(dev to "1")
        val engine = engine(device)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.LAUNCHED, manual = true)
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        assertFalse(store.ledger.session("bank")!!.restoreOnLeave)
    }

    // --- Values Android hides ----------------------------------------------------------------

    @Test
    fun `uses the stated original when Android hides the real value`() = runTest {
        val device = FakeDevice(dev to "1").apply { masked += dev }
        val engine = engine(device) { if (it == dev) "1" else null }
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        assertEquals("0", device.values[dev])
        engine.release("bank")
        assertEquals("1", device.values[dev])
    }

    @Test
    fun `reopening quickly keeps the stated original when Android hides the real value`() = runTest {
        val device = FakeDevice(dev to "0").apply { masked += dev }
        val engine = engine(device) { "0" }
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("bank")
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.release("bank")
        assertEquals("0", device.values[dev])
    }

    @Test
    fun `a wipe brings hidden debugging back`() = runTest {
        val device = FakeDevice(dev to "1", adb to "1").apply { masked += listOf(dev, adb) }
        val engine = engine(device) { "1" }
        engine.apply(profile("bank", rule(dev, "0")), Trigger.AUTOMATIC)
        device.androidWipesDeveloperOptions()
        engine.release("bank")
        assertEquals("1", device.values[adb])
        assertEquals("1", device.values[dev])
    }

    @Test
    fun `never fights over a value it cannot read`() = runTest {
        val device = FakeDevice(adb to "1").apply { masked += adb }
        val engine = engine(device)
        engine.apply(profile("bank", rule(adb, "0")), Trigger.AUTOMATIC)
        device.log.clear()
        engine.onOutsideChanges(setOf(adb))
        assertTrue(device.log.isEmpty())
    }

    @Test
    fun `releaseAll clears every session`() = runTest {
        val device = FakeDevice(dev to "1", brightness to "100")
        val engine = engine(device)
        engine.apply(profile("a", rule(dev, "0")), Trigger.AUTOMATIC)
        engine.apply(profile("b", rule(brightness, "1")), Trigger.LAUNCHED)
        engine.releaseAll()
        assertEquals("1", device.values[dev])
        assertEquals("100", device.values[brightness])
        assertTrue(store.ledger.isIdle)
    }
}
