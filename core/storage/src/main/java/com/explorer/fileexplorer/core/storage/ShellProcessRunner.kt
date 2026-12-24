package com.explorer.fileexplorer.core.storage

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Waits for a shell process with an optional deadline and returns `"exitCode\noutput"`.
 *
 * Output is read on its own thread so a command that never exits can't hold the binder call
 * forever; the deadline is enforced against the process, not the pipe. Output is capped and
 * decoded once, so multi-byte UTF-8 split across reads stays intact.
 */
internal object ShellProcessRunner {
    const val TIMEOUT_EXIT_CODE = 124
    const val MAX_OUTPUT_BYTES = 4 * 1024 * 1024
    private const val READER_DRAIN_MS = 2_000L

    /** A [timeoutMs] of 0 or less waits as long as the command runs. */
    fun run(process: Process, timeoutMs: Long, maxOutputBytes: Int = MAX_OUTPUT_BYTES): String {
        val output = BoundedOutput(maxOutputBytes)
        val reader = Thread({ output.readFrom(process.inputStream, process) }, "shizuku-shell-output")
        reader.isDaemon = true
        reader.start()
        return try {
            val finished = if (timeoutMs > 0) {
                process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            } else {
                process.waitFor()
                true
            }
            if (!finished) {
                process.destroyForcibly()
                reader.join(READER_DRAIN_MS)
                return "$TIMEOUT_EXIT_CODE\nShizuku command timed out after ${timeoutMs / 1000}s"
            }
            reader.join(READER_DRAIN_MS)
            "${process.exitValue()}\n${output.text()}"
        } finally {
            process.destroy()
            runCatching { process.inputStream.close() }
        }
    }

    private class BoundedOutput(private val maxBytes: Int) {
        private val bytes = ByteArrayOutputStream()

        fun readFrom(input: InputStream, process: Process) {
            val buffer = ByteArray(8192)
            try {
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    synchronized(bytes) {
                        val remaining = maxBytes - bytes.size()
                        bytes.write(buffer, 0, minOf(read, remaining))
                        if (read >= remaining) {
                            process.destroy()
                            return
                        }
                    }
                }
            } catch (_: java.io.IOException) {
                // The stream closes when the process is destroyed after a timeout.
            }
        }

        fun text(): String = synchronized(bytes) { bytes.toString(Charsets.UTF_8.name()) }
    }
}
