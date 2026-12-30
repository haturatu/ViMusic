@file:OptIn(UnstableApi::class)

package app.vimusic.android.utils

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.Cache.CacheException
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import java.io.File

fun Cache.isFullyCached(mediaId: String): Boolean {
    val length = ContentMetadata.getContentLength(getContentMetadata(mediaId))
    return length > 0L && isCached(mediaId, 0L, length)
}

class ReadOnlyException : CacheException("Cache is read-only")

class ConditionalReadOnlyCache(
    private val cache: Cache,
    private val readOnly: () -> Boolean
) : Cache by cache {
    private fun stub() = if (readOnly()) throw ReadOnlyException() else Unit

    override fun startFile(key: String, position: Long, length: Long): File {
        stub()
        return cache.startFile(key, position, length)
    }

    override fun commitFile(file: File, length: Long) {
        stub()
        cache.commitFile(file, length)
    }

    override fun releaseHoleSpan(holeSpan: CacheSpan) {
        // Releasing an already acquired hole is cleanup, not a cache write.
        // Throwing here leaves SimpleCache's per-key lock held forever after
        // CacheDataSink.startFile() is rejected in read-only mode.
        cache.releaseHoleSpan(holeSpan)
    }
}

fun Cache.readOnlyWhen(readOnly: () -> Boolean) = ConditionalReadOnlyCache(
    cache = this,
    readOnly = readOnly
)
