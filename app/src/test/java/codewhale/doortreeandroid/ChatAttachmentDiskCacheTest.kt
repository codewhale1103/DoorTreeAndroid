package codewhale.doortreeandroid

import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ChatAttachmentDiskCacheTest {
    private val root = Files.createTempDirectory("chat-cache-test").toFile()
    private val now = AtomicLong(1_800_000_000_000)
    private val bytes = byteArrayOf(1, 2, 3, 4)
    private fun cache(limit: Long = 100, age: Long = 10_000) = ChatAttachmentDiskCache(root, limit, age) { now.get() }
    @After fun cleanup() { root.deleteRecursively() }

    @Test fun reopeningAndRestartingReuseTheSameLocalAttachment() = runBlocking {
        val calls = AtomicInteger()
        val cache = cache()
        val first = cache.get("tenant", "path", "photo.jpg", 4) { calls.incrementAndGet(); bytes }
        val second = cache.get("tenant", "path", "photo.jpg", 4) { error("Unexpected download") }
        val restarted = cache().get("tenant", "path", "photo.jpg", 4) { error("Unexpected download after restart") }
        assertEquals(first, second); assertEquals(first, restarted); assertEquals(1, calls.get())
        assertArrayEquals(bytes, restarted.readBytes())
    }

    @Test fun simultaneousThumbnailsAndPreviewsShareOneDownload() = runBlocking {
        val cache = cache(); val calls = AtomicInteger(); val started = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        val requests = (1..5).map { async { cache.get("tenant", "path", "photo.jpg", 4) { calls.incrementAndGet(); started.complete(Unit); release.await(); bytes } } }
        started.await(); release.complete(Unit)
        val files = requests.awaitAll()
        assertEquals(1, calls.get()); assertEquals(1, files.distinct().size)
    }

    @Test fun closingOneViewDoesNotCancelADownloadNeededByAnotherView() = runBlocking {
        val cache = cache(); val calls = AtomicInteger(); val started = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        val first = async { cache.get("tenant", "path", "photo.jpg", 4) { calls.incrementAndGet(); started.complete(Unit); release.await(); bytes } }
        started.await(); first.cancelAndJoin()
        val second = async { cache.get("tenant", "path", "photo.jpg", 4) { calls.incrementAndGet(); bytes } }
        release.complete(Unit)
        assertArrayEquals(bytes, second.await().readBytes()); assertEquals(1, calls.get())
    }

    @Test fun cacheEntriesAreSeparatedByAccountAndStoragePath() = runBlocking {
        val cache = cache(); val calls = AtomicInteger()
        suspend fun load(user: String, path: String) = cache.get(user, path, "photo.jpg", 4) { calls.incrementAndGet(); bytes }
        val first = load("one", "same"); val other = load("two", "same"); val third = load("one", "different")
        assertEquals(3, calls.get()); assertNotEquals(first, other); assertNotEquals(first, third)
    }

    @Test fun expiredOrCorruptFilesAreDownloadedAgain() = runBlocking {
        val cache = cache(age = 100); val calls = AtomicInteger()
        suspend fun load() = cache.get("tenant", "path", "photo.jpg", 4) { calls.incrementAndGet(); bytes }
        val file = load(); now.addAndGet(101); load(); file.writeText("bad"); load()
        assertEquals(3, calls.get()); assertArrayEquals(bytes, file.readBytes())
    }

    @Test fun failedDownloadsCanRetryAndDoNotCreatePartialCacheEntries() = runBlocking {
        val cache = cache()
        assertTrue(runCatching { cache.get("tenant", "path", "photo.jpg", 4) { error("Offline") } }.isFailure)
        assertTrue(runCatching { cache.get("tenant", "path", "photo.jpg", 4) { byteArrayOf(1) } }.isFailure)
        val file = cache.get("tenant", "path", "photo.jpg", 4) { bytes }
        assertArrayEquals(bytes, file.readBytes()); assertEquals(1, root.walkTopDown().count { it.isFile })
    }

    @Test fun diskUsageIsBoundedAndOldestUnusedFilesAreEvicted() = runBlocking {
        val cache = cache(limit = 8)
        val first = cache.get("tenant", "one", "photo.jpg", 4) { bytes }; now.incrementAndGet()
        val second = cache.get("tenant", "two", "photo.jpg", 4) { bytes }; now.incrementAndGet()
        val third = cache.get("tenant", "three", "photo.jpg", 4) { bytes }
        assertFalse(first.exists()); assertTrue(second.exists()); assertTrue(third.exists())
        assertTrue(root.walkTopDown().filter(File::isFile).sumOf(File::length) <= 8)
    }
}
