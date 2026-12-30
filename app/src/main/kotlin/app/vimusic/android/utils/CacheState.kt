package app.vimusic.android.utils

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.FileDataSource
import app.vimusic.android.LocalPlayerServiceBinder
import app.vimusic.android.R
import app.vimusic.android.service.LOCAL_KEY_PREFIX
import app.vimusic.android.service.PlayerService
import app.vimusic.android.service.PrecacheService
import app.vimusic.android.service.downloadState
import app.vimusic.android.ui.components.themed.CircularProgressIndicator
import app.vimusic.android.ui.components.themed.HeaderIconButton
import app.vimusic.android.ui.components.themed.PrimaryButton
import app.vimusic.core.ui.LocalAppearance
import kotlinx.collections.immutable.ImmutableList
import java.io.FileNotFoundException

@Composable
fun PlaylistDownloadIcon(
    songs: ImmutableList<MediaItem>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val (colorPalette) = LocalAppearance.current

    val isDownloading by downloadState.collectAsStateWithLifecycle()
    val uncachedSongs = uncachedMediaItems(songs, isDownloading)

    AnimatedContent(
        targetState = isDownloading,
        label = "",
        transitionSpec = { fadeIn() togetherWith fadeOut() }
    ) { currentIsDownloading ->
        when {
            currentIsDownloading -> CircularProgressIndicator(modifier = Modifier.size(18.dp))

            uncachedSongs.isNotEmpty() -> HeaderIconButton(
                icon = R.drawable.download,
                color = colorPalette.text,
                onClick = {
                    PrecacheService.scheduleCache(context.applicationContext, uncachedSongs)
                },
                modifier = modifier
            )
        }
    }
}

@Composable
fun RowScope.PlaylistDownloadFloatingButton(songs: ImmutableList<MediaItem>) {
    val context = LocalContext.current
    val isDownloading by downloadState.collectAsStateWithLifecycle()
    val uncachedSongs = uncachedMediaItems(songs, isDownloading)

    if (!isDownloading && uncachedSongs.isNotEmpty()) PrimaryButton(
        icon = R.drawable.download,
        onClick = {
            PrecacheService.scheduleCache(context.applicationContext, uncachedSongs)
        }
    )
}

@Composable
private fun uncachedMediaItems(
    songs: ImmutableList<MediaItem>,
    cacheStateKey: Any?,
): List<MediaItem> {
    val uncached = ArrayList<MediaItem>(songs.size)
    songs.forEach { song ->
        if (!isCached(mediaId = song.mediaId, key = cacheStateKey)) uncached += song
    }
    return uncached
}

@OptIn(UnstableApi::class)
@Composable
fun isCached(
    mediaId: String,
    key: Any? = Unit,
    binder: PlayerService.Binder? = LocalPlayerServiceBinder.current
): Boolean {
    if (mediaId.startsWith(LOCAL_KEY_PREFIX)) return true

    val downloading by downloadState.collectAsStateWithLifecycle()
    return remember(mediaId, binder, downloading, key) {
        binder?.isCached(mediaId) == true
    }
}

@OptIn(UnstableApi::class)
class ConditionalCacheDataSourceFactory(
    private val cacheDataSourceFactory: CacheDataSource.Factory,
    private val upstreamDataSourceFactory: DataSource.Factory,
    private val shouldCache: (DataSpec) -> Boolean
) : DataSource.Factory {
    init {
        cacheDataSourceFactory.setUpstreamDataSourceFactory(upstreamDataSourceFactory)
    }

    override fun createDataSource() = object : DataSource {
        private var selectedFactory: DataSource.Factory = upstreamDataSourceFactory
        private val transferListeners = mutableListOf<TransferListener>()
        private var source: DataSource? = null
        private lateinit var request: DataSpec
        private var bytesRead = 0L

        private fun createSource(factory: DataSource.Factory) = factory.createDataSource().apply {
            transferListeners.forEach { addTransferListener(it) }
        }

        private fun replaceSource(factory: DataSource.Factory) {
            // A failed CacheDataSource or ranged reopen can still own an
            // upstream HTTP/3 call. Close it before publishing its replacement
            // so an abandoned stream cannot keep native resources or a cache
            // hole lock alive.
            runCatching { source?.close() }
            selectedFactory = factory
            source = createSource(factory)
        }

        private fun currentSource(): DataSource = source ?: createSource(selectedFactory).also { source = it }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = runCatching {
            currentSource().read(buffer, offset, length)
        }.getOrElse { error ->
            if (
                selectedFactory === cacheDataSourceFactory &&
                (error is FileDataSource.FileDataSourceException ||
                        error.findCause<FileNotFoundException>() != null)
            ) {
                // Reopen at the first byte not yet returned to the extractor.
                replaceSource(upstreamDataSourceFactory)
                currentSource().open(request.subrange(bytesRead))
                currentSource().read(buffer, offset, length)
            } else {
                throw error
            }
        }.also { if (it > 0) bytesRead += it }

        override fun addTransferListener(transferListener: TransferListener) {
            source?.addTransferListener(transferListener)
            transferListeners += transferListener
        }

        override fun open(dataSpec: DataSpec): Long {
            request = dataSpec
            bytesRead = 0L
            val factory =
                if (shouldCache(dataSpec)) cacheDataSourceFactory else upstreamDataSourceFactory
            replaceSource(factory)

            return runCatching {
                currentSource().open(dataSpec)
            }.getOrElse {
                if (
                    it is ReadOnlyException ||
                    it.findCause<ReadOnlyException>() != null ||
                    it is FileDataSource.FileDataSourceException ||
                    it.findCause<FileNotFoundException>() != null
                ) {
                    replaceSource(upstreamDataSourceFactory)
                    currentSource().open(dataSpec)
                } else throw it
            }
        }

        override fun getUri() = source?.uri
        override fun close() {
            source?.close()
            source = null
        }
    }
}
