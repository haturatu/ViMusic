package app.vimusic.core.data.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionsTest {
    @Test
    fun sameReleaseIsNotAnUpdateForEitherTransport() {
        for (buildType in listOf("RELEASE", "DEBUG", "NIGHTLY")) {
            for (flavor in listOf("", "-HTTP2ONLY")) {
                val installed = "1.5.14$flavor-$buildType".installedVersion
                assertEquals("v1.5.14".version, installed)
                assertFalse("v1.5.14".version > installed)
            }
        }
    }

    @Test
    fun actualNewerReleaseStillWinsAndOlderReleaseDoesNot() {
        for (flavor in listOf("", "-HTTP2ONLY")) {
            val installed = "1.5.14$flavor-RELEASE".installedVersion
            assertTrue("v1.5.15".version > installed)
            assertTrue("v1.6.0".version > installed)
            assertFalse("v1.5.13".version > installed)
        }
    }
}
