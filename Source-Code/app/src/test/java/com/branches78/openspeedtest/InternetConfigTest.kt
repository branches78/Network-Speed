package com.branches78.openspeedtest

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class InternetConfigTest {

    private val index = File(System.getProperty("webRoot") ?: "../web", "index.html").readText()

    @Test
    fun replacesServerListWithCloudflare() {
        val patched = InternetConfig.patchIndex(index, PageTweaks.script("Iniciar prueba", "Detener prueba", "Repetir prueba"))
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
        assertTrue(patched.contains("window.__ostLabels={start:'Iniciar prueba',stop:'Detener prueba',again:'Repetir prueba'};"))
        assertTrue(patched.contains(PageTweaks.JS + "</script>\n</body>"))
        // Fondo de la app desde el primer dibujado (sin destello negro del tema oscuro).
        assertTrue(patched.contains("html,body{background-color:#101826!important}"))
        assertTrue(patched.indexOf("#101826") < patched.indexOf("</head>"))
        // La gráfica de relleno de app.svg se oculta: el selector debe coincidir con sus puntos.
        val svg = File(System.getProperty("webRoot") ?: "../web", "assets/images/app.svg").readText()
        assertTrue(svg.contains("points=\"0,50 0.00,16.91 3.51,43.13 "))
        assertTrue(patched.contains("#graphc1>polygon[points^=\"0,50 0.00,16.91 3.51,43.13 \"]"))
        assertTrue(patched.length > index.length - 200)
    }

    @Test
    fun localServerPageKeepsItsServerList() {
        // Contra un servidor de la red se usa la misma página, pero midiendo contra ese servidor.
        val page = InternetConfig.injectTweaks(index, PageTweaks.script("Iniciar prueba", "Detener prueba", "Repetir prueba"))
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
    fun meterShowsScaleFromTheStart() {
        // Sin la intro (aro azul + logo): el medidor con su escala se ve desde el inicio.
        val patched = InternetConfig.injectTweaks(index, PageTweaks.script("Iniciar prueba", "Detener prueba", "Repetir prueba"))
        assertTrue(patched.contains("#intro-Desk,#intro-Mob{display:none!important}"))
        assertTrue(patched.contains("#UI-Desk,#UI-Mob{display:block!important;opacity:1!important}"))
        assertTrue(index.contains("id=" + '"' + "OpenSpeedTest-UI" + '"'))
    }
}
