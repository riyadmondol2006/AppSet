package com.riyadm.appset.core

/** Reads and writes device settings. The engine only ever talks to this. */
interface SettingsGateway {
    suspend fun read(key: SettingKey): ReadResult

    /** A null [value] removes the key. */
    suspend fun write(key: SettingKey, value: String?): WriteResult
}

sealed interface ReadResult {
    /**
     * @param trusted false when Android hides the real value from apps and returns a stand-in, as
     * Android 17 does for USB debugging and Developer options.
     */
    data class Value(val value: String?, val trusted: Boolean = true) : ReadResult
    data class Failed(val problem: Problem, val detail: String? = null) : ReadResult
}

sealed interface WriteResult {
    data object Ok : WriteResult
    data class Failed(val problem: Problem, val detail: String? = null) : WriteResult
}

interface LedgerStore {
    suspend fun load(): Ledger

    /** Must be durable by the time it returns. */
    suspend fun save(ledger: Ledger)
}
