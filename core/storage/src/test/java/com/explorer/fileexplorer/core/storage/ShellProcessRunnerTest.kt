package com.explorer.fileexplorer.core.storage

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShellProcessRunnerTest {

    @Test
    fun `a command that never exits is killed at the deadline`() {
        val process = FakeProcess(BlockingInput(), exitAfterMs = null)
        val started = System.nanoTime()
        val response = ShellProcessRunner.run(process, timeoutMs = 300)
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

        assertTrue(response.startsWith("${ShellProcessRunner.TIMEOUT_EXIT_CODE}\n"), response)
        assertTrue(process.forciblyDestroyed, "the process should be killed")
        assertTrue(elapsedMs < 5_000, "returned after $elapsedMs ms")
    }

    @Test
    fun `exit code and output come back together`() {
        val process = FakeProcess(ByteArrayInputStream("a.txt\nb.txt\n".toByteArray()), exitAfterMs = 0, exitCode = 0)
        assertEquals("0\na.txt\nb.txt\n", ShellProcessRunner.run(process, timeoutMs = 5_000))
    }

    @Test
    fun `failing command keeps its exit code`() {
        val process = FakeProcess(ByteArrayInputStream("ls: x: No such file".toByteArray()), exitAfterMs = 0, exitCode = 1)
        assertEquals("1\nls: x: No such file", ShellProcessRunner.run(process, timeoutMs = 5_000))
    }

    @Test
    fun `multi-byte UTF-8 split across reads stays intact`() {
        val bytes = "Größe 日本語".toByteArray(Charsets.UTF_8)
        val process = FakeProcess(OneByteAtATime(bytes), exitAfterMs = 0, exitCode = 0)
        assertEquals("0\nGröße 日本語", ShellProcessRunner.run(process, timeoutMs = 5_000))
    }

    @Test
    fun `no limit waits for a slow command`() {
        val process = FakeProcess(ByteArrayInputStream("done".toByteArray()), exitAfterMs = 400, exitCode = 0)
        assertEquals("0\ndone", ShellProcessRunner.run(process, timeoutMs = 0))
        assertTrue(!process.forciblyDestroyed)
    }

    @Test
    fun `output is capped`() {
        val process = FakeProcess(ByteArrayInputStream(ByteArray(10_000) { 'x'.code.toByte() }), exitAfterMs = 0, exitCode = 0)
        val response = ShellProcessRunner.run(process, timeoutMs = 5_000, maxOutputBytes = 1_000)
        assertEquals(1_000, response.substringAfter('\n').length)
    }

    private class FakeProcess(
        private val input: InputStream,
        exitAfterMs: Long?,
        private val exitCode: Int = 0,
    ) : Process() {
        private val exited = CountDownLatch(1)
        @Volatile var forciblyDestroyed = false

        init {
            if (exitAfterMs != null) {
                Thread {
                    Thread.sleep(exitAfterMs)
                    exited.countDown()
                }.apply { isDaemon = true }.start()
            }
        }

        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = InputStream.nullInputStream()
        override fun waitFor(): Int {
            exited.await()
            return exitCode
        }
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = exited.await(timeout, unit)
        override fun exitValue(): Int {
            check(exited.count == 0L) { "process has not exited" }
            return exitCode
        }
        override fun destroy() {
            input.close()
        }
        override fun destroyForcibly(): Process {
            forciblyDestroyed = true
            input.close()
            exited.countDown()
            return this
        }
    }

    /** Blocks on read until closed, like the pipe of a command that never writes or exits. */
    private class BlockingInput : InputStream() {
        private val closed = CountDownLatch(1)
        override fun read(): Int {
            closed.await()
            return -1
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            closed.await()
            return -1
        }
        override fun close() = closed.countDown()
    }

    private class OneByteAtATime(private val bytes: ByteArray) : InputStream() {
        private var index = 0
        override fun read(): Int = if (index < bytes.size) bytes[index++].toInt() and 0xff else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (index >= bytes.size) return -1
            b[off] = bytes[index++]
            return 1
        }
    }
}
