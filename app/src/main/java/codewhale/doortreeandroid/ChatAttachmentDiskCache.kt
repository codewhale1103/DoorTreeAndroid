package codewhale.doortreeandroid

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// Storage paths are immutable. Disk entries and concurrent downloads are scoped
// to the signed-in account, independently of a chat composable's lifetime.
internal class ChatAttachmentDiskCache(
    private val root: File,
    private val maxBytes: Long = 100L * 1024 * 1024,
    private val maxAgeMillis: Long = 30L * 24 * 60 * 60 * 1000,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloads = mutableMapOf<String, Deferred<File>>()

    suspend fun get(accountId: String, path: String, name: String, expectedSize: Long,
                    download: suspend () -> ByteArray): File = withContext(Dispatchers.IO) {
        val key = "${digest(accountId)}/${digest("$path|$expectedSize")}"
        val file = File(File(root, key), safeName(name))
        val task = mutex.withLock {
            downloads[key]?.takeUnless { it.isCompleted }?.let { return@withLock it }
            downloads.remove(key)
            if (file.isFile && file.length() == expectedSize && clock() - file.lastModified() < maxAgeMillis) {
                file.setLastModified(clock())
                return@withContext file
            }
            file.delete()
            val task = scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                val bytes = download()
                check(bytes.isNotEmpty() && bytes.size.toLong() == expectedSize) { "Incomplete chat attachment." }
                mutex.withLock {
                    file.parentFile?.mkdirs()
                    val temporary = File.createTempFile("download-", ".tmp", file.parentFile)
                    try {
                        temporary.writeBytes(bytes)
                        check(temporary.renameTo(file)) { "Could not cache chat attachment." }
                        file.setLastModified(clock())
                        prune()
                    } finally { temporary.delete() }
                }
                file
            }
            downloads[key] = task
            task.invokeOnCompletion {
                scope.launch { mutex.withLock { if (downloads[key] === task) downloads.remove(key) } }
            }
            task.start()
            task
        }
        task.await()
    }

    private fun prune() {
        val now = clock()
        val files = root.walkTopDown().filter { it.isFile }.toList()
        val active = files.filter {
            if (now - it.lastModified() >= maxAgeMillis) { it.delete(); false } else true
        }.sortedBy { it.lastModified() }
        var total = active.sumOf { it.length() }
        for (file in active) {
            if (total <= maxBytes) break
            val size = file.length()
            if (file.delete()) total -= size
        }
        root.walkBottomUp().filter { it.isDirectory && it != root && it.list()?.isEmpty() == true }.forEach { it.delete() }
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun safeName(value: String): String = value.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^\\p{L}\\p{N} ._()-]"), "_").take(180)
        .takeUnless { it.isBlank() || it == "." || it == ".." } ?: "attachment"
}
