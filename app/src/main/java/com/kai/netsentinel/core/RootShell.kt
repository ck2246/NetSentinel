package com.kai.netsentinel.core

import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object RootShell {
    data class Result(val code: Int, val stdout: String, val stderr: String) {
        val ok: Boolean get() = code == 0
        val output: String get() = stdout.trim()
    }

    fun run(script: String, timeoutMs: Long = 20_000L): Result {
        return try {
            val process = ProcessBuilder("su", "-c", script).start()
            runCatching { process.outputStream.close() }
            val out = StringBuilder()
            val err = StringBuilder()
            val outThread = thread(name = "su-stdout", isDaemon = true) {
                runCatching {
                    InputStreamReader(process.inputStream, Charsets.UTF_8).use { reader ->
                        val buf = CharArray(4096)
                        while (true) {
                            val n = reader.read(buf)
                            if (n < 0) break
                            out.append(buf, 0, n)
                        }
                    }
                }
            }
            val errThread = thread(name = "su-stderr", isDaemon = true) {
                runCatching {
                    InputStreamReader(process.errorStream, Charsets.UTF_8).use { reader ->
                        val buf = CharArray(2048)
                        while (true) {
                            val n = reader.read(buf)
                            if (n < 0) break
                            err.append(buf, 0, n)
                        }
                    }
                }
            }
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                outThread.join(500)
                errThread.join(500)
                return Result(-1, out.toString(), "命令执行超时（${timeoutMs}ms）")
            }
            outThread.join(1000)
            errThread.join(1000)
            Result(process.exitValue(), out.toString(), err.toString())
        } catch (t: Throwable) {
            Result(-1, "", t.message ?: t.javaClass.simpleName)
        }
    }

    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
