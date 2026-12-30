package app.vimusic.android.service

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.workmanager.WorkManagerScheduler
import app.vimusic.android.Database
import app.vimusic.android.R
import app.vimusic.android.appContainer
import app.vimusic.android.preferences.PlayerPreferences
import app.vimusic.android.preferences.DataPreferences
import app.vimusic.android.utils.isFullyCached
import app.vimusic.android.utils.ActionReceiver
import app.vimusic.android.utils.download
import app.vimusic.android.utils.launchDatabaseAction
import app.vimusic.android.utils.safeUnregisterReceiver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.Executor

// While the class is not a singleton (lifecycle), there should only be one download state at a time
private val mutableDownloadState = MutableStateFlow(false)
val downloadState = mutableDownloadState.asStateFlow()

private const val DOWNLOAD_NOTIFICATION_UPDATE_INTERVAL = 1000L // default
private const val DOWNLOAD_WORK_NAME = "precacher-work"

/**
 * DownloadService keeps the first DownloadManager returned by a service class and reuses it after
 * that service instance is destroyed. Its executor and listeners therefore need process lifetime,
 * not PrecacheService lifetime.
 */
private val precacheScope = CoroutineScope(
    Dispatchers.IO + SupervisorJob() + CoroutineName("Precache-Process-Scope")
)
private val precacheExecutor = Executor { command -> precacheScope.launch { command.run() } }
private val batch = PrecacheBatch().also { tracker ->
    precacheScope.launch {
        tracker.progress.collectLatest { progress ->
            if (progress?.finished == true) {
                delay(3000)
                tracker.dismissResult(progress)
            }
        }
    }
}
internal val precacheProgress = batch.progress
private val downloadManagerLock = Any()

@Volatile
private var processDownloadManager: DownloadManager? = null

private val downloadListener = object : DownloadManager.Listener {
    override fun onInitialized(downloadManager: DownloadManager) {
        mutableDownloadState.value = !downloadManager.isIdle
    }

    override fun onIdle(downloadManager: DownloadManager) {
        mutableDownloadState.value = false
    }

    override fun onDownloadChanged(
        downloadManager: DownloadManager,
        download: Download,
        finalException: Exception?,
    ) {
        mutableDownloadState.value = !downloadManager.isIdle

        when (download.state) {
            Download.STATE_COMPLETED -> batch.finish(download.request.id, saved = true)
            Download.STATE_FAILED -> batch.finish(download.request.id, saved = false)
        }

        if (download.state == Download.STATE_COMPLETED && download.contentLength > 0L) {
            val songId = download.request.id
            val contentLength = download.contentLength

            precacheScope.launch {
                runCatching {
                    Database.upsertFormatContentLength(songId, contentLength)
                }.onFailure(Throwable::printStackTrace)
            }
        }
    }

    override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
        batch.finish(download.request.id, saved = false)
        mutableDownloadState.value = !downloadManager.isIdle
    }
}

@OptIn(UnstableApi::class)
private var sharedIndex: DefaultDownloadIndex? = null

@OptIn(UnstableApi::class)
@Synchronized
private fun downloadIndex(context: Context): DefaultDownloadIndex =
    sharedIndex ?: run {
        val applicationContext = context.applicationContext
        val cache = PlayerService.sharedCache(applicationContext)
        val databaseProvider = PlayerService.createDatabaseProvider(applicationContext)
        // Preserve the existing internal-storage index. Completed downloads on one SD card
        // must stay associated with that card's cache files.
        val indexName = if (applicationContext.appContainer.application.sdCardCacheDir != null) {
            "SdCard${cache.uid.toULong().toString(16)}"
        } else {
            ""
        }
        DefaultDownloadIndex(databaseProvider, indexName).also { sharedIndex = it }
    }

@OptIn(UnstableApi::class)
internal fun precacheRecord(context: Context, mediaId: String): Download? = try {
    downloadIndex(context).getDownload(mediaId)
} catch (error: IOException) {
    Log.w("PrecacheService", "Cannot read precache index", error)
    null
}

@OptIn(UnstableApi::class)
internal class PrecacheRecovery {
    private val attempted = mutableSetOf<String>()

    @Synchronized
    internal fun claim(id: String, state: Int, stopReason: Int): Boolean =
        stopReason == Download.STOP_REASON_NONE &&
            (state == Download.STATE_FAILED || state == Download.STATE_COMPLETED) &&
            attempted.add(id)

    suspend fun recover(context: Context, mediaId: String) {
        if (PlayerPreferences.pauseCache) return
        val cache = PlayerService.sharedCache(context)
        if (cache.isFullyCached(mediaId) || cache.getCachedSpans(mediaId).isEmpty()) return
        val record = precacheRecord(context, mediaId) ?: return
        if (DataPreferences.cacheFavoritesOnly && !context.appContainer.precacheRepository.isFavorite(mediaId)) return
        if (withContext(Dispatchers.Main.immediate) { processDownloadManager?.downloadsPaused == true }) return
        if (!claim(mediaId, record.state, record.stopReason)) return
        context.download<PrecacheService>(record.request).onFailure {
            Log.w("PrecacheService", "Cannot resume precache", it)
        }
    }
}

@OptIn(UnstableApi::class)
private fun processDownloadManager(context: Context): DownloadManager =
    processDownloadManager ?: synchronized(downloadManagerLock) {
        processDownloadManager ?: run {
            val applicationContext = context.applicationContext
            val cache = PlayerService.sharedCache(applicationContext)
            val upstreamFactory = NewPipeAudioMediaSourceFactory.createUpstreamDataSourceFactory(
                context = applicationContext,
                resolveDashManifestUri = NewPipeAudioMediaSourceFactory::resolveDashManifestUri
            )
            val cacheDataSourceFactory = CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(upstreamFactory)

            DownloadManager(
                applicationContext,
                downloadIndex(applicationContext),
                DefaultDownloaderFactory(cacheDataSourceFactory, precacheExecutor)
            ).apply {
                maxParallelDownloads = 3
                minRetryCount = 1
                requirements = Requirements(Requirements.NETWORK)
                addListener(downloadListener)
            }.also { processDownloadManager = it }
        }
    }

@OptIn(UnstableApi::class)
internal suspend fun completedDownloadIds(context: Context): Set<String> {
    return kotlinx.coroutines.withContext(Dispatchers.IO) {
        buildSet {
            downloadIndex(context).getDownloads(Download.STATE_COMPLETED).use { cursor ->
                while (cursor.moveToNext()) add(cursor.download.request.id)
            }
        }
    }
}

@OptIn(UnstableApi::class)
class PrecacheService : DownloadService(
    /* foregroundNotificationId             = */ ServiceNotifications.download.notificationId!!,
    /* foregroundNotificationUpdateInterval = */ DOWNLOAD_NOTIFICATION_UPDATE_INTERVAL,
    /* channelId                            = */ ServiceNotifications.download.id,
    /* channelNameResourceId                = */ R.string.pre_cache,
    /* channelDescriptionResourceId         = */ 0
) {
    private val downloadNotificationHelper by lazy {
        DownloadNotificationHelper(
            /* context = */ this,
            /* channelId = */ ServiceNotifications.download.id
        )
    }

    private val notificationActionReceiver = NotificationActionReceiver()

    inner class NotificationActionReceiver : ActionReceiver("app.vimusic.android.precache") {
        val cancel by action { context, _ ->
            batch.clear()
            runCatching {
                sendPauseDownloads(
                    /* context         = */ context,
                    /* clazz           = */ PrecacheService::class.java,
                    /* foreground      = */ true
                )
            }.recoverCatching {
                sendPauseDownloads(
                    /* context         = */ context,
                    /* clazz           = */ PrecacheService::class.java,
                    /* foreground      = */ false
                )
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        notificationActionReceiver.register()
    }

    override fun getDownloadManager(): DownloadManager = processDownloadManager(this)

    override fun getScheduler() = WorkManagerScheduler(this, DOWNLOAD_WORK_NAME)

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int
    ) = NotificationCompat
        .Builder(
            /* context = */ this,
            /* notification = */ downloadNotificationHelper.buildProgressNotification(
                /* context            = */ this,
                /* smallIcon          = */ R.drawable.download,
                /* contentIntent      = */ null,
                /* message            = */ precacheProgress.value?.takeUnless { it.finished }?.let {
                    getString(R.string.precache_progress, it.saved, it.total)
                },
                /* downloads          = */ downloads,
                /* notMetRequirements = */ notMetRequirements
            )
        )
        .setChannelId(ServiceNotifications.download.id)
        .addAction(
            NotificationCompat.Action.Builder(
                /* icon = */ R.drawable.close,
                /* title = */ getString(R.string.cancel),
                /* intent = */ notificationActionReceiver.cancel.pendingIntent
            ).build()
        )
        .build()

    override fun onDestroy() {
        super.onDestroy()

        safeUnregisterReceiver(notificationActionReceiver)
    }

    companion object {
        fun scheduleCache(context: Context, mediaItems: Iterable<MediaItem>) {
            val items = mediaItems.distinctBy(MediaItem::mediaId)
            context.applicationContext.appContainer.databaseScope.launchDatabaseAction {
                val app = context.applicationContext
                val repository = app.appContainer.precacheRepository
                val targets = items.filterNot { it.isLocal }
                    .filter { !DataPreferences.cacheFavoritesOnly || repository.isFavorite(it.mediaId) }
                    .associateBy { it.mediaId }
                batch.enqueue(targets.keys.toList()).forEach { id ->
                    cacheMediaItem(app, targets.getValue(id))
                }
            }
        }

        fun scheduleCache(context: Context, mediaItem: MediaItem) = scheduleCache(context, listOf(mediaItem))

        private suspend fun cacheMediaItem(context: Context, mediaItem: MediaItem) {
            val repository = context.appContainer.precacheRepository
            val downloadRequest = DownloadRequest
                .Builder(
                    /* id      = */ mediaItem.mediaId,
                    /* uri     = */ mediaItem.mediaId.toUri()
                )
                .setCustomCacheKey(mediaItem.mediaId)
                .setData(mediaItem.mediaId.encodeToByteArray())
                .build()

            val error = repository.insertMediaItem(mediaItem).exceptionOrNull()
                ?: context.download<PrecacheService>(downloadRequest).exceptionOrNull()
            error?.let {
                if (it is CancellationException) throw it

                Log.e("PrecacheService", "Failed to enqueue song", it)
                batch.finish(mediaItem.mediaId, saved = false)
            }
        }
    }
}
