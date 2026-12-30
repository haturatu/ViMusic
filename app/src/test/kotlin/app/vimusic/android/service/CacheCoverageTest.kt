package app.vimusic.android.service

import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.DefaultContentMetadata
import app.vimusic.android.utils.isFullyCached
import java.lang.reflect.Proxy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheCoverageTest {
    private fun cache(length: Long, prefix: Long): Cache {
        val metadata = DefaultContentMetadata.EMPTY.copyWithMutationsApplied(
            ContentMetadataMutations.setContentLength(ContentMetadataMutations(), length)
        )
        return Proxy.newProxyInstance(Cache::class.java.classLoader, arrayOf(Cache::class.java)) { _, method, args ->
            when (method.name) {
                "getContentMetadata" -> metadata
                "isCached" -> args[1] == 0L && (args[2] as Long) <= prefix
                else -> error("Unexpected cache operation ${method.name}")
            }
        } as Cache
    }

    @Test
    fun onlyKnownAndFullyCoveredResourcesAreAvailableOffline() {
        assertFalse(cache(-1, 50).isFullyCached("song"))
        assertFalse(cache(0, 0).isFullyCached("song"))
        assertFalse(cache(100, 0).isFullyCached("song"))
        assertFalse(cache(100, 50).isFullyCached("song"))
        assertTrue(cache(100, 100).isFullyCached("song"))
    }
}
