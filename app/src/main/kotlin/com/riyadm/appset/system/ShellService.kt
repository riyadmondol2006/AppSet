package com.riyadm.appset.system

import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Created by Shizuku inside its own process. Nothing from the rest of the app is available here. */
class ShellService : IShellService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun run(command: Array<String>): String = try {
        // Arguments go straight to the program. No shell is involved, so nothing can be injected.
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        process.outputStream.close()
        val output = StringBuilder()
        val reader = Thread { runCatching { process.inputStream.bufferedReader().use { output.append(it.readText()) } } }
        reader.start()
        if (process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            reader.join(1_000)
            "${process.exitValue()}\n$output"
        } else {
            process.destroyForcibly()
            "-1\nTimed out"
        }
    } catch (error: Exception) {
        "-1\n${error.message}"
    }

    private companion object {
        const val TIMEOUT_SECONDS = 10L
    }
}
