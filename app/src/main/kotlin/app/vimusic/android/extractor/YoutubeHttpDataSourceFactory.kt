@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.vimusic.android.extractor

import android.net.Uri
import android.util.Log
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.util.concurrent.atomic.AtomicLong

class YoutubeHttpDataSourceFactory(
    private val rnParameterEnabled: Boolean,
    upstreamFactory: HttpDataSource.Factory = DefaultHttpDataSource.Factory()
) : DataSource.Factory {
    private val requestNumber = AtomicLong()
    private val upstream = upstreamFactory

    override fun createDataSource(): DataSource = Source(upstream.createDataSource())

    private inner class Source(
        private val upstream: DataSource
    ) : DataSource by upstream {
        override fun open(dataSpec: DataSpec): Long {
            val youtubeDataSpec = dataSpec.forYoutube()
            return runCatching {
                upstream.open(youtubeDataSpec)
            }.onFailure { error ->
                val response = error as? InvalidResponseCodeException
                    ?: error.cause as? InvalidResponseCodeException
                if (response != null) {
                    Log.w(
                        TAG,
                        "YouTube stream request failed status=${response.responseCode} " +
                            "method=${youtubeDataSpec.httpMethodName} " +
                            "uri=${youtubeDataSpec.uri}"
                    )
                }
            }.getOrThrow()
        }
    }

    private fun DataSpec.forYoutube(): DataSpec {
        val originalUrl = uri.toString()
        val isVideoPlaybackUrl = uri.path?.startsWith("/videoplayback") == true
        val isVisionOsStream = YoutubeParsingHelper.isVisionOsStreamingUrl(originalUrl)
        var requestUrl = originalUrl

        if (isVideoPlaybackUrl && rnParameterEnabled && !requestUrl.contains(RN_PARAMETER)) {
            requestUrl += "$RN_PARAMETER${requestNumber.getAndIncrement()}"
        }

        val builder = buildUpon()

        // Keep Media3's requested position so the upstream can validate ranged responses.
        builder.setHttpRequestHeaders(
            youtubeHeaders(requestUrl, isVisionOsStream, httpRequestHeaders)
        )

        if (isVideoPlaybackUrl && isVisionOsStream) {
            builder.setHttpMethod(DataSpec.HTTP_METHOD_POST).setHttpBody(VISION_OS_POST_BODY)
        }

        return builder
            .setUri(Uri.parse(requestUrl))
            .build()
    }

    private fun youtubeHeaders(
        requestUrl: String,
        isVisionOsStream: Boolean,
        originalHeaders: Map<String, String>,
    ): Map<String, String> = buildMap {
        putAll(originalHeaders)

        if (YoutubeParsingHelper.isWebStreamingUrl(requestUrl)) {
            put("Origin", YOUTUBE_BASE_URL)
            put("Referer", YOUTUBE_BASE_URL)
            put("Sec-Fetch-Dest", "empty")
            put("Sec-Fetch-Mode", "cors")
            put("Sec-Fetch-Site", "cross-site")
        }

        put("TE", "trailers")
        val userAgent = if (isVisionOsStream) {
            YoutubeParsingHelper.getVisionOsUserAgent(null)
        } else {
            NewPipeDownloader.USER_AGENT
        }
        put("User-Agent", userAgent)
        put("Accept-Encoding", "identity")
    }

    private val DataSpec.httpMethodName: String
        get() = when (httpMethod) {
            DataSpec.HTTP_METHOD_GET -> "GET"
            DataSpec.HTTP_METHOD_POST -> "POST"
            DataSpec.HTTP_METHOD_HEAD -> "HEAD"
            else -> httpMethod.toString()
        }

    companion object {
        private const val TAG = "YoutubeHttpDataSource"
        private const val RN_PARAMETER = "&rn="
        private const val YOUTUBE_BASE_URL = "https://www.youtube.com"
        private val VISION_OS_POST_BODY = byteArrayOf(0x78, 0)
    }
}
