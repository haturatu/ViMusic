package app.vimusic.android.service

import androidx.media3.exoplayer.offline.Download
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrecacheRecoveryTest {
    private val recovery = PrecacheRecovery()

    @Test
    fun retriesEachIncompleteRecordOnlyOncePerPlayerService() {
        assertTrue(recovery.claim("a", Download.STATE_FAILED, Download.STOP_REASON_NONE))
        assertFalse(recovery.claim("a", Download.STATE_COMPLETED, Download.STOP_REASON_NONE))
        assertTrue(recovery.claim("b", Download.STATE_COMPLETED, Download.STOP_REASON_NONE))
        assertFalse(recovery.claim("b", Download.STATE_FAILED, Download.STOP_REASON_NONE))
    }

    @Test
    fun leavesActivePausedAndRemovingDownloadsAlone() {
        for (state in listOf(
            Download.STATE_QUEUED,
            Download.STATE_DOWNLOADING,
            Download.STATE_STOPPED,
            Download.STATE_REMOVING,
            Download.STATE_RESTARTING
        )) {
            assertFalse(recovery.claim("a", state, Download.STOP_REASON_NONE))
        }
        assertFalse(recovery.claim("a", Download.STATE_FAILED, 1))
        assertTrue(recovery.claim("a", Download.STATE_FAILED, Download.STOP_REASON_NONE))
    }
}
