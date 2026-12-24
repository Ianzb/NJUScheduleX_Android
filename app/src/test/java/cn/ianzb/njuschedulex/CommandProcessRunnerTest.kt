// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandProcessRunnerTest {
    @Test fun outputIsBounded() {
        val output = "x".repeat(CommandProcessRunner.MAX_OUTPUT_CHARS + 2048)
        val process = FixedOutputProcess(output, exitCode = 0)
        val result = CommandProcessRunner.run(process, timeoutMs = 1_000L)
        val finished = result as CommandProcessResult.Finished
        assertEquals(0, finished.exitCode)
        assertEquals(CommandProcessRunner.MAX_OUTPUT_CHARS, finished.output.length)
        assertTrue(finished.outputTruncated)
        assertFalse(process.destroyed)
    }

    @Test fun shortOutputIsTrimmedAndNotTruncated() {
        val process = FixedOutputProcess(" ok \n", exitCode = 3)
        val result = CommandProcessRunner.run(process, timeoutMs = 1_000L)
        val finished = result as CommandProcessResult.Finished
        assertEquals(3, finished.exitCode)
        assertEquals("ok", finished.output)
        assertFalse(finished.outputTruncated)
    }

    @Test fun drainsOutputBeyondLimitBeforeChildCanExit() {
        val child = object : FixedOutputProcess("x".repeat(65536), 0) {
            override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
                val deadline = System.nanoTime() + unit.toNanos(timeout)
                while (inputStream.available() > 0 && System.nanoTime() < deadline) Thread.sleep(1)
                return inputStream.available() == 0
            }
        }
        val result = CommandProcessRunner.run(child, timeoutMs = 1_500L, maxOutputChars = 32)
        assertEquals(CommandProcessResult.Finished(0, "x".repeat(32), true), result)
    }

    @Test fun timesOutAndDestroysProcess() {
        val process = object : FixedOutputProcess("", 0) {
            override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = false
        }
        assertEquals(CommandProcessResult.TimedOut, CommandProcessRunner.run(process, timeoutMs = 60L))
        assertTrue(process.destroyed)
    }

    private open class FixedOutputProcess(
        private val output: String,
        private val exitCode: Int,
    ) : Process() {
        var destroyed = false
            private set
        private val input = ByteArrayInputStream(output.toByteArray(Charsets.UTF_8))

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = input

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int = exitCode

        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = true

        override fun exitValue(): Int = exitCode

        override fun destroy() {
            destroyed = true
        }

        override fun destroyForcibly(): Process {
            destroyed = true
            return this
        }
    }
}
