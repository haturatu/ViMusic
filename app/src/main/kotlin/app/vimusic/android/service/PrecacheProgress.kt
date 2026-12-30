package app.vimusic.android.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class PrecacheProgress(val total: Int, val saved: Int, val failed: Int) {
    val finished get() = saved + failed == total
}

// Only manual requests belong to the current batch. Media3 also reports older downloads.
internal class PrecacheBatch {
    private val requests = mutableMapOf<String, Boolean>()
    private val mutableProgress = MutableStateFlow<PrecacheProgress?>(null)
    val progress = mutableProgress.asStateFlow()

    @Synchronized
    fun enqueue(ids: List<String>): List<String> {
        val added = ids.filter { requests.putIfAbsent(it, false) == null }
        if (added.isEmpty()) return added
        val previous = progress.value?.takeUnless { it.finished }
        mutableProgress.value = previous?.copy(total = previous.total + added.size)
            ?: PrecacheProgress(added.size, 0, 0)
        return added
    }

    @Synchronized
    fun finish(id: String, saved: Boolean) {
        if (requests[id] != false) return
        requests[id] = true
        val current = checkNotNull(progress.value)
        val next = if (saved) current.copy(saved = current.saved + 1)
        else current.copy(failed = current.failed + 1)
        if (next.finished) requests.clear()
        mutableProgress.value = next
    }

    @Synchronized
    fun dismissResult(result: PrecacheProgress) {
        if (progress.value === result && result.finished) mutableProgress.value = null
    }

    @Synchronized
    fun clear() {
        requests.clear()
        mutableProgress.value = null
    }
}
