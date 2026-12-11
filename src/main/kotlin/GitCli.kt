import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.concurrent.thread

class GitException(message: String) : Exception(message)

class GitResult(val exitCode: Int, val stdout: ByteArray, val stderr: String) {
    val text: String get() = String(stdout, Charsets.UTF_8)
}

class GitCli(val root: File, private val executable: String = "git") {

    fun run(args: List<String>, stdin: ByteArray? = null, allowedExitCodes: Set<Int> = setOf(0)): GitResult {
        val command = listOf(executable, "-c", "core.quotepath=off", "-c", "color.ui=false") + args
        val process = try {
            ProcessBuilder(command).directory(root).start()
        } catch (e: Exception) {
            throw GitException("Cannot start '$executable': ${e.message}")
        }
        val stderrBuffer = ByteArrayOutputStream()
        val stderrReader = thread(isDaemon = true) { copy(process.errorStream, stderrBuffer) }
        val stdinWriter = thread(isDaemon = true) {
            process.outputStream.use { out -> if (stdin != null) out.write(stdin) }
        }
        val stdoutBuffer = ByteArrayOutputStream()
        copy(process.inputStream, stdoutBuffer)
        val exitCode = process.waitFor()
        stderrReader.join()
        stdinWriter.join()
        val result = GitResult(exitCode, stdoutBuffer.toByteArray(), String(stderrBuffer.toByteArray(), Charsets.UTF_8))
        if (exitCode !in allowedExitCodes) {
            throw GitException("git ${args.joinToString(" ")} failed ($exitCode): ${result.stderr.trim()}")
        }
        return result
    }

    fun text(vararg args: String): String = run(args.toList()).text

    fun runForPaths(prefix: List<String>, paths: List<String>, chunkSize: Int = 100) {
        paths.chunked(chunkSize).forEach { chunk -> run(prefix + "--" + chunk) }
    }

    fun commonDir(): File {
        val raw = text("rev-parse", "--git-common-dir").trim()
        val dir = File(raw)
        return if (dir.isAbsolute) dir else File(root, raw)
    }

    private fun copy(input: InputStream, out: ByteArrayOutputStream) {
        input.use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
            }
        }
    }

    companion object {
        fun findTopLevel(start: File, executable: String = "git"): File? = try {
            File(GitCli(start, executable).text("rev-parse", "--show-toplevel").trim())
        } catch (e: GitException) {
            null
        }
    }
}
