package com.networkspeed.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class InternetConfigTest {

    private val index = File(System.getProperty("webRoot") ?: "../web", "index.html").readText()

    @Test
    fun replacesServerListWithCloudflare() {
        val patched = InternetConfig.patchIndex(index, PageTweaks.script("Start test", "Stop test", "Run test again", "Download", "Upload", "Could not connect"))
        assertTrue(patched.contains("\"ServerName\":\"Cloudflare\""))
        assertTrue(patched.contains("https://speed.cloudflare.com/__down?bytes=25000000&r="))
        assertTrue(patched.contains("https://speed.cloudflare.com/__up?r="))
        assertTrue(patched.contains("var pingFile = \"Ping\";"))
        assertTrue(patched.contains("var pingMethod = \"POST\";"))
        assertTrue(patched.contains("\"Ping\":\"https://speed.cloudflare.com/__up?r=\""))
        assertFalse(patched.contains("__down?bytes=0"))
        assertFalse(patched.contains("\"Download\":\"downloading\""))
        assertFalse(patched.contains("var pingFile = \"Upload\";"))
        // The rest of the page stays untouched.
        assertTrue(patched.contains("var ulDataSize = 30;"))
        // Page tweaks injected before </body>.
        assertTrue(patched.contains("window.__ostLabels={start:'Start test',stop:'Stop test',again:'Run test again',down:'Download',up:'Upload',error:'Could not connect'};"))
        assertTrue(patched.contains(PageTweaks.JS + "</script>\n</body>"))
        // App background from the first frame (no black flash from the dark theme).
        assertTrue(patched.contains("html,body{background-color:#101826!important;overflow:hidden}"))
        assertTrue(patched.indexOf("#101826") < patched.indexOf("</head>"))
        // The original UI (drawing, loading and credits) is hidden from the first frame.
        assertTrue(patched.contains("#OpenSpeedtest,#OpenSpeedTest-UI{position:absolute!important"))
        assertTrue(patched.contains("#loading_app,.Credits{display:none!important}"))
        assertTrue(patched.length > index.length - 200)
    }

    @Test
    fun localServerPageKeepsItsServerList() {
        // Against a network server the same page is used, but testing against that server.
        val page = InternetConfig.injectTweaks(index, PageTweaks.script("Start test", "Stop test", "Run test again", "Download", "Upload", "Could not connect"))
        assertTrue(page.contains("\"Download\":\"downloading\""))
        assertTrue(page.contains("var pingFile = \"Upload\";"))
        assertTrue(page.contains("var pingMethod = \"GET\";"))
        assertFalse(page.contains("speed.cloudflare.com"))
        assertTrue(page.contains(PageTweaks.JS + "</script>\n</body>"))
    }

    private fun web(path: String) = File(System.getProperty("webRoot") ?: "../web", path).readText()

    @Test
    fun meterCenterStaysEmptyAfterTest() {
        // When finished, the engine no longer writes "OpenSpeedTest™" in the center of the gauge.
        val js = web("assets/js/app-2.5.4.min.js")
        val original = "fb=Ba+" + '"' + "\\u2122" + '"'
        assertTrue(js.contains(original))
        val engine = EngineText.patchEngine(js)
        assertFalse(engine.contains(original))
        assertTrue(engine.contains("fb=" + '"' + '"'))
    }

    @Test
    fun newInterfaceUsesOriginalMeter() {
        // The new UI takes the gauge from the desktop drawing: those pieces must exist.
        val svg = web("assets/images/app.svg")
        for (id in listOf("mainGaugebg-Desk", "mainGaugeBlue-Desk", "mainGaugeWhite-Desk", "downSymbolDesk", "upSymbolDesk",
            "oDoLiveSpeed", "oDoLiveStatus", "downResult", "upRestxt", "pingResult", "jitterDesk")) {
            assertTrue(id, svg.contains("id=\"$id\""))
        }
        assertTrue(svg.contains("<g id=\"UI-Desk\">"))
        assertTrue(svg.contains("class=\"oDo-Meter\" xlink:href=\"#oDoMeter\""))
        assertTrue(index.contains("id=" + '"' + "OpenSpeedTest-UI" + '"'))
        // Video qualities in the UI.
        for (q in listOf("'SD',3", "'HD',5", "'FHD',10", "'2K',15", "'4K',25", "'8K',100")) assertTrue(PageTweaks.JS.contains(q))
    }
}
