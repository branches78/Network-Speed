package com.networkspeed.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class InternetConfigTest {

    private val index = File(System.getProperty("webRoot") ?: "../web", "index.html").readText()

    @Test
    fun replacesServerListWithCloudflare() {
        val patched = InternetConfig.patchIndex(index, PageTweaks.script("Iniciar prueba", "Detener prueba", "Repetir prueba", "Descarga", "Carga", "No se pudo conectar"))
        assertTrue(patched.contains("\"ServerName\":\"Cloudflare\""))
        assertTrue(patched.contains("https://speed.cloudflare.com/__down?bytes=25000000&r="))
        assertTrue(patched.contains("https://speed.cloudflare.com/__up?r="))
        assertTrue(patched.contains("var pingFile = \"Ping\";"))
        assertTrue(patched.contains("var pingMethod = \"POST\";"))
        assertTrue(patched.contains("\"Ping\":\"https://speed.cloudflare.com/__up?r=\""))
        assertFalse(patched.contains("__down?bytes=0"))
        assertFalse(patched.contains("\"Download\":\"downloading\""))
        assertFalse(patched.contains("var pingFile = \"Upload\";"))
        // El resto de la página queda intacto.
        assertTrue(patched.contains("var ulDataSize = 30;"))
        // Ajustes de la página inyectados antes de </body>.
        assertTrue(patched.contains("window.__ostLabels={start:'Iniciar prueba',stop:'Detener prueba',again:'Repetir prueba',down:'Descarga',up:'Carga',error:'No se pudo conectar'};"))
        assertTrue(patched.contains(PageTweaks.JS + "</script>\n</body>"))
        // Fondo de la app desde el primer dibujado (sin destello negro del tema oscuro).
        assertTrue(patched.contains("html,body{background-color:#101826!important;overflow:hidden}"))
        assertTrue(patched.indexOf("#101826") < patched.indexOf("</head>"))
        // La interfaz original (dibujo, carga y créditos) se oculta desde el primer dibujado.
        assertTrue(patched.contains("#OpenSpeedtest,#OpenSpeedTest-UI{position:absolute!important"))
        assertTrue(patched.contains("#loading_app,.Credits{display:none!important}"))
        assertTrue(patched.length > index.length - 200)
    }

    @Test
    fun localServerPageKeepsItsServerList() {
        // Contra un servidor de la red se usa la misma página, pero midiendo contra ese servidor.
        val page = InternetConfig.injectTweaks(index, PageTweaks.script("Iniciar prueba", "Detener prueba", "Repetir prueba", "Descarga", "Carga", "No se pudo conectar"))
        assertTrue(page.contains("\"Download\":\"downloading\""))
        assertTrue(page.contains("var pingFile = \"Upload\";"))
        assertTrue(page.contains("var pingMethod = \"GET\";"))
        assertFalse(page.contains("speed.cloudflare.com"))
        assertTrue(page.contains(PageTweaks.JS + "</script>\n</body>"))
    }

    private fun web(path: String) = File(System.getProperty("webRoot") ?: "../web", path).readText()

    @Test
    fun meterCenterStaysEmptyAfterTest() {
        // Al terminar, el motor ya no escribe "OpenSpeedTest™" en el centro del medidor.
        val js = web("assets/js/app-2.5.4.min.js")
        val original = "fb=Ba+" + '"' + "\\u2122" + '"'
        assertTrue(js.contains(original))
        val engine = EngineText.patchEngine(js)
        assertFalse(engine.contains(original))
        assertTrue(engine.contains("fb=" + '"' + '"'))
    }

    @Test
    fun newInterfaceUsesOriginalMeter() {
        // La interfaz nueva se lleva el medidor del dibujo de escritorio: esas piezas deben existir.
        val svg = web("assets/images/app.svg")
        for (id in listOf("mainGaugebg-Desk", "mainGaugeBlue-Desk", "mainGaugeWhite-Desk", "downSymbolDesk", "upSymbolDesk",
            "oDoLiveSpeed", "oDoLiveStatus", "downResult", "upRestxt", "pingResult", "jitterDesk")) {
            assertTrue(id, svg.contains("id=\"$id\""))
        }
        assertTrue(svg.contains("<g id=\"UI-Desk\">"))
        assertTrue(svg.contains("class=\"oDo-Meter\" xlink:href=\"#oDoMeter\""))
        assertTrue(index.contains("id=" + '"' + "OpenSpeedTest-UI" + '"'))
        // Calidades de video en la interfaz.
        for (q in listOf("'SD',3", "'HD',5", "'FHD',10", "'2K',15", "'4K',25", "'8K',100")) assertTrue(PageTweaks.JS.contains(q))
    }
}
