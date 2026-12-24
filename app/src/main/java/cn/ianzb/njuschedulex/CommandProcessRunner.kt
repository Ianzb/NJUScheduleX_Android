// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.io.Reader
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal sealed class CommandProcessResult {
    data class Finished(
        val exitCode: Int,
        val output: String,
        val outputTruncated: Boolean = false,
    ) : CommandProcessResult()

    data object TimedOut : CommandProcessResult()
}

internal object CommandProcessRunner {
    const val MAX_OUTPUT_CHARS = 64 * 1024

    fun run(
        process: Process,
        timeoutMs: Long,
        maxOutputChars: Int = MAX_OUTPUT_CHARS,
    ): CommandProcessResult {
        // Drain merged stdout/stderr while the child runs, even after the capture limit.
        val outputTask = FutureTask {
            process.inputStream.bufferedReader().use { readBounded(it, maxOutputChars) }
        }
        val budget = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        val start = System.nanoTime()
        try {
            // Give short commands a chance to exit before reading. Never open a timed-out child's pipe.
            val initialWait = minOf(50L, timeoutMs)
            val exited = process.waitFor(initialWait, TimeUnit.MILLISECONDS)
            if (!exited && initialWait == timeoutMs) {
                process.destroyForcibly()
                return CommandProcessResult.TimedOut
            }
            Thread(outputTask, "CommandOutput").apply { isDaemon = true }.start()
            val left = (budget - (System.nanoTime() - start)).coerceAtLeast(0L)
            if (!exited && !process.waitFor(left, TimeUnit.NANOSECONDS)) {
                process.destroyForcibly()
                return CommandProcessResult.TimedOut
            }
            val remaining = (budget - (System.nanoTime() - start)).coerceAtLeast(0L)
            val (output, truncated) = outputTask.get(remaining, TimeUnit.NANOSECONDS)
            return CommandProcessResult.Finished(process.exitValue(), output.trim(), truncated)
        } catch (_: TimeoutException) {
            return CommandProcessResult.TimedOut
        } catch (t: Throwable) {
            process.destroyForcibly()
            if (t is InterruptedException) Thread.currentThread().interrupt()
            throw t
        } finally {
            outputTask.cancel(true)
            closeStreams(process)
        }
    }

    private fun readBounded(reader: Reader, maxChars: Int): Pair<String, Boolean> {
        val limit = maxChars.coerceAtLeast(0)
        val out = StringBuilder(minOf(limit, 4096))
        val buffer = CharArray(4096)
        var truncated = false
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            if (out.length + count > limit) {
                val remaining = (limit - out.length).coerceAtLeast(0)
                if (remaining > 0) out.append(buffer, 0, remaining)
                truncated = true
                continue
            }
            out.append(buffer, 0, count)
        }
        return out.toString() to truncated
    }

    private fun closeStreams(process: Process) {
        try {
            process.outputStream.close()
        } catch (_: Throwable) {
        }
        try {
            process.inputStream.close()
        } catch (_: Throwable) {
        }
        try {
            process.errorStream.close()
        } catch (_: Throwable) {
        }
    }
}
