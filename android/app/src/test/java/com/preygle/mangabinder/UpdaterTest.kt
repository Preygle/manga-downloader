package com.preygle.mangabinder

import com.preygle.mangabinder.update.checksumFor
import com.preygle.mangabinder.update.compareVersions
import com.preygle.mangabinder.update.versionFromReleaseUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdaterTest {
    @Test fun `versions compare numerically, not as text`() {
        assertEquals(1, compareVersions("0.10.0", "0.9.3"))
        assertEquals(-1, compareVersions("0.1.2", "0.1.10"))
        assertEquals(0, compareVersions("1.2.0", "1.2"))
        assertEquals(1, compareVersions("1.0.0", "0.99.99"))
    }

    @Test fun `checksum is found for the apk in a sha256sum listing`() {
        val a = "a".repeat(64)
        val b = "B".repeat(64)
        val listing = "$a  mangabinder.exe\n$b *MangaBinder.apk\n"
        assertEquals("b".repeat(64), checksumFor(listing, "MangaBinder.apk"))
        assertNull(checksumFor(listing, "Missing.apk"))
        assertNull(checksumFor("abc  MangaBinder.apk", "MangaBinder.apk")) // not a SHA-256
    }

    @Test fun `version comes from the releases-latest redirect`() {
        assertEquals("0.1.3", versionFromReleaseUrl("https://github.com/Preygle/manga-downloader/releases/tag/v0.1.3"))
        assertNull(versionFromReleaseUrl("https://github.com/Preygle/manga-downloader/releases"))
        assertNull(versionFromReleaseUrl(null))
    }
}
