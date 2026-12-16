package com.liton.cinesync.web

import org.junit.Assert.assertEquals
import org.junit.Test

class WebUserAgentTest {
    @Test
    fun stripsWebViewMarkersWhileKeepingTheInstalledEngine() {
        val default = "Mozilla/5.0 (Linux; Android 14; Pixel 7 Build/UQ1A.240205.004; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.135 " +
            "Mobile Safari/537.36"
        assertEquals(
            "Mozilla/5.0 (Linux; Android 14; Pixel 7 Build/UQ1A.240205.004) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.135 " +
                "Mobile Safari/537.36",
            cleanWebUserAgent(default),
        )
    }

    @Test
    fun leavesAStandardChromeUserAgentUnchanged() {
        val chrome = "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        assertEquals(chrome, cleanWebUserAgent(chrome))
    }
}
