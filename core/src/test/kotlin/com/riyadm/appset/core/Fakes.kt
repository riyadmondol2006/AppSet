package com.riyadm.appset.core

/** An in-memory device. Mirrors what Android does with missing keys, refusals and hidden values. */
class FakeDevice(vararg initial: Pair<SettingKey, String>) : SettingsGateway {
    val values: MutableMap<SettingKey, String> = initial.toMap().toMutableMap()
    val log = mutableListOf<Pair<SettingKey, String?>>()
    val rejected = mutableSetOf<SettingKey>()
    val unreadable = mutableSetOf<SettingKey>()
    val masked = mutableSetOf<SettingKey>()
    var beforeWrite: (SettingKey) -> Unit = {}

    override suspend fun read(key: SettingKey): ReadResult = when (key) {
        in unreadable -> ReadResult.Failed(Problem.UNREADABLE)
        in masked -> ReadResult.Value("0", trusted = false)
        else -> ReadResult.Value(values[key])
    }

    override suspend fun write(key: SettingKey, value: String?): WriteResult {
        beforeWrite(key)
        if (key in rejected) return WriteResult.Failed(Problem.REJECTED)
        log += key to value
        if (value == null) values.remove(key) else values[key] = value
        return WriteResult.Ok
    }

    /**
     * What the Developer options screen does when it is opened while the menu is off. The real one
     * takes its time, so tests can also have it done in parts.
     */
    fun androidWipesDeveloperOptions(keys: List<SettingKey> = DeveloperOptions.guardedKeys) {
        keys.forEach { key ->
            // It writes "0" even into options that were never set.
            values[key] = if (key.name.endsWith("_scale")) "1.0" else "0"
        }
        values[Keys.DEVELOPER_OPTIONS] = "0"
    }
}

class FakeStore(var ledger: Ledger = Ledger()) : LedgerStore {
    var saves = 0
    var full = false
    override suspend fun load(): Ledger = ledger
    override suspend fun save(ledger: Ledger) {
        if (full) throw java.io.IOException("No space left on device")
        saves++
        this.ledger = ledger
    }
}

fun global(name: String) = SettingKey(SettingTable.GLOBAL, name)
fun secure(name: String) = SettingKey(SettingTable.SECURE, name)
fun system(name: String) = SettingKey(SettingTable.SYSTEM, name)

fun rule(key: SettingKey, value: String, after: AfterUse = AfterUse.Original, enabled: Boolean = true) =
    Rule(id = key.toString(), key = key, label = key.name, value = value, after = after, enabled = enabled)

fun profile(name: String, vararg rules: Rule) = Profile(packageName = name, label = name, rules = rules.toList(), automatic = true)
