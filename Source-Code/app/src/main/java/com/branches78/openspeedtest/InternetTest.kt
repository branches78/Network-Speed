package com.branches78.openspeedtest

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceResponse
import android.webkit.WebView
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Prueba de velocidad de internet con el mismo motor e interfaz web de OpenSpeedTest.
 *
 * El repositorio solo trae la versión para red local. Para medir internet se usa la misma página
 * (index.html + assets/ incluidos en el APK), con la lista de servidores apuntando a los
 * endpoints públicos de speed.cloudflare.com, que aceptan peticiones desde cualquier origen (CORS *).
 */
object InternetConfig {
    private const val CLOUDFLARE = "https://speed.cloudflare.com"

    // El motor añade "?n=<aleatorio>" al final de cada URL; el parámetro "r=" lo absorbe.
    // Cloudflare limita cada descarga a menos de 100 MB: se piden 25 MB por conexión, en bucle.
    // Ping: POST vacío a /__up. Cloudflare lo responde en ~3 ms; una descarga de 0 bytes (/__down)
    // pasa por un programa que tarda ~19 ms más y eso inflaba el ping (GET sobre /__up devuelve 400).
    // Un POST sin cuerpo ni Content-Type no necesita petición CORS previa.
    private const val SERVER_LIST = """var openSpeedTestServerList = [
        {"ServerName":"Cloudflare", "Download":"$CLOUDFLARE/__down?bytes=25000000&r=", "Upload":"$CLOUDFLARE/__up?r=", "Ping":"$CLOUDFLARE/__up?r=", "ServerIcon":"DefaultIcon"}
      ];"""

    private val listRegex = Regex("""var openSpeedTestServerList = \[[\s\S]*?];""")
    private val pingFileRegex = Regex("""var pingFile = "[A-Za-z]+";""")
    private val pingMethodRegex = Regex("""var pingMethod = "[A-Za-z]+";""")

    /**
     * Devuelve index.html con los servidores de Cloudflare en lugar de los de la red local y con
     * [tweaksScript] (ver [PageTweaks.script]) inyectado al final.
     */
    fun patchIndex(html: String, tweaksScript: String): String {
        require(listRegex.containsMatchIn(html)) { "index.html: openSpeedTestServerList no encontrado" }
        require(pingFileRegex.containsMatchIn(html)) { "index.html: pingFile no encontrado" }
        require(pingMethodRegex.containsMatchIn(html)) { "index.html: pingMethod no encontrado" }
        val withServers = html
            .replaceFirst(listRegex, Regex.escapeReplacement(SERVER_LIST))
            .replaceFirst(pingFileRegex, Regex.escapeReplacement("""var pingFile = "Ping";"""))
            .replaceFirst(pingMethodRegex, Regex.escapeReplacement("""var pingMethod = "POST";"""))
        return injectTweaks(withServers, tweaksScript)
    }

    /**
     * Colores de la app que deben estar desde el primer dibujado: sin esto, con el sistema en modo
     * oscuro la página se ve un momento casi negra (su tema oscuro) hasta que corre el script del final.
     * También oculta la gráfica de relleno que trae app.svg en Download/Upload (puntos fijos que
     * parecen un test ya hecho); el motor la borra y dibuja la real al medir, y esa no se oculta.
     * Y muestra desde el inicio el medidor con su escala (grupo UI-*) en lugar de la intro de la página
     * (aro azul con el logo de OpenSpeedTest, grupo intro-*), que el motor solo cambiaba al empezar.
     */
    private const val EARLY_STYLE = "<style>html,body{background-color:#101826!important}" +
        ".Cards{fill:#1B2638!important}.main-Gaugebg{stroke:#1B2638!important}" +
        "#graphc1>polygon[points^=\"0,50 0.00,16.91 3.51,43.13 \"]," +
        "#graphc2>polygon[points^=\"0,50 0.00,16.91 3.51,43.13 \"]{display:none}" +
        "#intro-Desk,#intro-Mob{display:none!important}" +
        "#UI-Desk,#UI-Mob{display:block!important;opacity:1!important}</style>"

    /**
     * Añade los colores de la app al <head> y [tweaksScript] al final de la página (también para
     * pruebas contra servidores locales).
     */
    fun injectTweaks(html: String, tweaksScript: String): String {
        require(html.contains("</body>")) { "index.html: </body> no encontrado" }
        return html.replaceFirst("</head>", "$EARLY_STYLE\n</head>")
            .replaceFirst("</body>", "<script>$tweaksScript</script>\n</body>")
    }
}

/**
 * Ajustes de la página de OpenSpeedTest dentro de la app (pestaña Internet y pruebas entre dispositivos):
 *  - oculta el botón de modo oscuro (luna/sol), el botón de opciones "<...>" y la IP;
 *  - muestra los créditos con los colores de la app y en su idioma (sus enlaces abren el navegador);
 *  - desactiva los enlaces a openspeedtest.com (toda la interfaz estaba dentro de un enlace, por eso
 *    el foco naranja del control remoto caía sobre el logo y se veía cortado);
 *  - redibuja el botón Start más grande y con texto traducido ("Iniciar prueba"), y le da el foco;
 *  - mientras la prueba corre, ese mismo botón aparece debajo del medidor como "Detener prueba", y al
 *    terminar como "Repetir prueba" (la página original no permite detener ni repetir sin recargar);
 *    avisa a la app con OSTApp.started() / finished() / stop() / repeat().
 * Es defensivo: si la página de un servidor es de otra versión y falta algo, simplemente lo ignora.
 */
object PageTweaks {
    private const val JS_INTERFACE = "OSTApp"
    const val PRESS_ENTER = "document.dispatchEvent(new KeyboardEvent('keypress',{key:'Enter'}))"

    /** Script completo con los textos del botón en el idioma de la app. */
    fun script(startLabel: String, stopLabel: String, againLabel: String, credits: List<String>? = null): String {
        val cr = credits?.joinToString(",", prefix = ",cr:[", postfix = "]") { jsString(it) }.orEmpty()
        return "window.__ostLabels={start:${jsString(startLabel)},stop:${jsString(stopLabel)},again:${jsString(againLabel)}$cr};$JS"
    }

    fun script(context: Context): String = script(
        context.getString(R.string.start_test_full),
        context.getString(R.string.stop_test),
        context.getString(R.string.run_again),
        // Línea de créditos en el idioma de la app: [enlace 1, texto, enlace 2, texto]. El aviso de
        // copyright se deja tal cual.
        listOf(
            context.getString(R.string.credits_name),
            context.getString(R.string.credits_is),
            context.getString(R.string.credits_oss),
            context.getString(R.string.credits_end),
        ),
    )

    private fun jsString(s: String): String =
        "'" + s.replace("\\", "\\\\").replace("'", "\\'").replace("<", "\\x3c").replace("\n", " ") + "'"

    /**
     * La página avisa a la app (siempre en el hilo principal): [onStarted] al empezar la prueba,
     * [onFinished] al terminar, [onStop] al pulsar "Detener prueba" y [onRepeat] al pulsar
     * "Repetir prueba". La página pide [labelProvider] ("Servidor: …") para mostrarlo bajo el ping.
     */
    @SuppressLint("JavascriptInterface", "AddJavascriptInterface")
    fun listen(
        web: WebView,
        onStarted: () -> Unit,
        onFinished: () -> Unit,
        onStop: () -> Unit,
        onRepeat: () -> Unit,
        labelProvider: () -> String,
    ) {
        web.addJavascriptInterface(object {
            // Se llama desde el hilo de JavaScript: labelProvider solo lee un valor @Volatile.
            @JavascriptInterface
            fun serverLabel(): String = labelProvider()

            @JavascriptInterface
            fun started() {
                web.post(onStarted)
            }

            @JavascriptInterface
            fun finished() {
                web.post(onFinished)
            }

            @JavascriptInterface
            fun stop() {
                web.post(onStop)
            }

            @JavascriptInterface
            fun repeat() {
                web.post(onRepeat)
            }
        }, JS_INTERFACE)
    }

    // Un solo botón que cambia según el estado: "Iniciar prueba" -> "Detener prueba" (mientras corre,
    // debajo del medidor, en lugar de la barra de progreso fina, que se oculta desde el principio)
    // -> "Repetir prueba" (al terminar). Al empezar pasa al medidor de inmediato y aparece con él.
    // Geometría (unidades del SVG de la página), centrada donde estaba el botón original:
    // escritorio/TV (viewBox 586x346) y móvil (viewBox 295.9x363.3, entre el medidor y las tarjetas).
    const val JS = """(function(){
if(window.__ostTweaks)return;window.__ostTweaks=true;
var L=window.__ostLabels||{start:'Start',stop:'Stop',again:'Start'};
var css='#nightmode,#daymode,#nightmode-Mob,#daymode-Mob,#settingsDesk,#settingsMob,#ipDesk,#ipMob{display:none!important}'
+'.ostBtn,.ostBtn:focus,a,a:focus{outline:none!important}'
+'.ostBtn:focus{filter:drop-shadow(0 0 2px #fff) drop-shadow(0 0 6px #3DA6FF)}'
+'html,body{background-color:#101826!important}'
+'.Credits,.Credits a{color:#A9B6C8!important}.Credits{padding:4px 12px}'
+'.ostServer{fill:#A9B6C8;font-size:12px;font-family:Roboto-Medium,Roboto;font-weight:500;text-anchor:middle}'
+'.Cards{fill:#1B2638!important}.main-Gaugebg{stroke:#1B2638!important}.progressbg{stroke:#24324A!important}'
+'.uiBg,.oDoLive-Status,.oDo-Meter{fill:#A9B6C8!important}'
+'.oDoLive-Speed,.rtext,.rtextnum,.rtextmbms,.jitter-Mob,.ConnectError{fill:#F2F5F9!important}';
var st=document.createElement('style');st.textContent=css;(document.head||document.documentElement).appendChild(st);
var XL='http://www.w3.org/1999/xlink';
var GEO={startButtonDesk:['UI-Desk',64.6,291.4,168,42],startButtonMob:['UI-Mob',76.6,260,144,36]};
var autoRun=location.search.toLowerCase().indexOf('run')>=0;
var state=autoRun?'running':'idle';
var ready=false,focused=false,placed=false,notified=false,allDone=false;
function app(m){if(window.OSTApp&&window.OSTApp[m])window.OSTApp[m]();}
function label(t){var s=document.getElementById('playButton');if(!s)return;var x=s.querySelector('text');if(x)x.textContent=t;}
function hideProgress(){
['progressStatus-Desk','progressStatus-Mob'].forEach(function(id){var p=document.getElementById(id);if(p)p.style.display='none';});
document.querySelectorAll('use').forEach(function(u){var h=u.getAttributeNS(XL,'href')||u.getAttribute('href');if(h==='#progressBar')u.style.display='none';});}
function start(){if(state==='idle'){state='running';if(ready){label(L.stop);place();}}}
function onButton(){
if(state==='idle'){start();}
else if(state==='running'){if(window.OSTApp)app('stop');else location.replace(location.pathname);}
else{if(window.OSTApp)app('repeat');else location.reload();}}
function setup(){
var s=document.getElementById('playButton');if(!s)return false;
s.setAttribute('viewBox','0 0 400 100');
var r=s.querySelector('rect');if(r){r.setAttribute('x','4');r.setAttribute('y','4');r.setAttribute('width','392');r.setAttribute('height','92');r.setAttribute('rx','16');r.setAttribute('ry','16');}
var x=s.querySelector('text');if(x){x.setAttribute('x','200');x.setAttribute('y','64');x.textContent=state==='running'?L.stop:L.start;}
Object.keys(GEO).forEach(function(id){var b=document.getElementById(id),g=GEO[id];if(!b)return;
b.setAttribute('x',g[1]);b.setAttribute('y',g[2]);b.setAttribute('width',g[3]);b.setAttribute('height',g[4]);
b.setAttribute('tabindex','0');b.setAttribute('class','startButton ostBtn');b.addEventListener('click',onButton);});
document.addEventListener('keypress',function(e){if(e.key==='Enter')start();},true);
hideProgress();
// La intro está oculta: el botón pasa ya al grupo del medidor y el centro empieza sin "...".
place();
var o=document.getElementById('oDoLiveSpeed');if(o&&state==='idle'&&o.textContent==='...')o.textContent='';
// El motor escribe "All done" varias veces al cerrar la prueba: se borra en cuanto aparece (antes
// de dibujarse) y se recuerda que terminó.
var st0=document.getElementById('oDoLiveStatus');
if(st0&&window.MutationObserver)new MutationObserver(function(){
if((st0.textContent||'').indexOf('All done')>=0){allDone=true;st0.textContent='';}
}).observe(st0,{childList:true,characterData:true,subtree:true});
server();
return true;}
function credits(){var c=document.querySelector('.Credits');if(!c||!L.cr||L.cr.length!==4)return;
var a=c.querySelectorAll('a'),p=c.querySelector('p');if(a.length<2||!p)return;var a1=a[0],a2=a[1];
a1.textContent=L.cr[0];a2.textContent=L.cr[2];
while(c.firstChild&&c.firstChild!==p)c.removeChild(c.firstChild);
c.insertBefore(a1,p);c.insertBefore(document.createTextNode(L.cr[1]),p);c.insertBefore(a2,p);c.insertBefore(document.createTextNode(L.cr[3]),p);}
credits();
function server(){
var t=(window.OSTApp&&window.OSTApp.serverLabel)?String(window.OSTApp.serverLabel()):'';if(!t)return;
var d=document.querySelector('svg.Desktop');
if(d&&!d.querySelector('.ostServer')){var x=document.createElementNS('http://www.w3.org/2000/svg','text');
x.setAttribute('class','ostServer');x.setAttribute('x','446.45');x.setAttribute('y','333');x.textContent=t;d.appendChild(x);}
// En vertical las tarjetas llegan al borde del SVG: se alarga un poco para dejar el texto pegado bajo el ping.
var v=document.querySelector('svg.Mobile');
if(v&&!v.querySelector('.ostServer')){v.setAttribute('viewBox','0 0 295.9 380');var y=document.createElementNS('http://www.w3.org/2000/svg','text');
y.setAttribute('class','ostServer');y.setAttribute('x','148.15');y.setAttribute('y','376');y.style.fontSize='10px';y.textContent=t;v.appendChild(y);}}
// En pantallas táctiles no se da el foco por código: el resaltado quedaría fijo sin usar el control remoto.
var TOUCH=!!(window.matchMedia&&window.matchMedia('(pointer:coarse)').matches);
function focusVisible(){if(TOUCH)return true;var ok=false;Object.keys(GEO).forEach(function(id){var b=document.getElementById(id);if(!b||ok)return;var r=b.getBoundingClientRect();if(r.width>0&&r.height>0){b.focus();ok=true;}});return ok;}
function place(){
if(placed)return;placed=true;
Object.keys(GEO).forEach(function(id){var b=document.getElementById(id),g=document.getElementById(GEO[id][0]);if(!b||!g)return;
g.appendChild(b);b.style.display='';b.style.opacity='1';});
focused=false;}
setInterval(function(){
document.querySelectorAll('a').forEach(function(a){if(a.closest('.Credits')){a.setAttribute('tabindex','-1');return;}a.removeAttribute('href');a.removeAttributeNS(XL,'href');a.removeAttribute('target');a.setAttribute('tabindex','-1');});
if(!ready)ready=setup();
if(!ready)return;
if(!focused)focused=focusVisible();
var s=document.getElementById('oDoLiveStatus');var t=s?(s.textContent||''):'';
if(state==='idle'&&t)start();
if(t.indexOf('All done')>=0){allDone=true;s.textContent='';t='';}
if(state!=='done'&&(allDone||t.indexOf('Check your network')>=0)){
state='done';label(L.again);place();focusVisible();app('finished');return;}
if(state==='running'){
if(!notified){notified=true;app('started');}
if(!placed){label(L.stop);place();}}
},300);
})();"""
}

/**
 * Sirve la web incluida en el APK bajo un origen https propio (el dominio reservado para esto en
 * Android), sin servidor HTTP: el WebView pide los archivos y se responden desde assets/.
 */
object LocalWeb {
    const val HOST = "appassets.androidplatform.net"
    const val INTERNET_URL = "https://$HOST/web/index.html"

    fun intercept(context: Context, url: Uri): WebResourceResponse? {
        if (url.host != HOST) return null
        val path = url.path.orEmpty().removePrefix("/")
        if (!path.startsWith("web/") || path.split('/').any { it == ".." }) return notFound()
        return try {
            val body = if (path == "web/index.html") {
                val html = context.assets.open(path).use { it.readBytes().decodeToString() }
                ByteArrayInputStream(InternetConfig.patchIndex(html, PageTweaks.script(context)).toByteArray())
            } else {
                EngineText.open(context, path)
            }
            val type = mimeType(path)
            WebResourceResponse(type.substringBefore(';'), if (type.contains("charset")) "utf-8" else null, body)
        } catch (_: IOException) {
            notFound()
        }
    }

    /**
     * Prueba contra un servidor de la red: se carga su dirección ([baseUrl]), pero la página
     * (index.html) y sus archivos (assets/) se responden desde el APK, para que la interfaz sea
     * siempre la misma que la de la pestaña Internet. Todo lo demás (/downloading, /upload) va al
     * servidor real, desde su propio origen: sin problemas de CORS.
     */
    fun interceptServerPage(context: Context, url: Uri, baseUrl: String): WebResourceResponse? {
        val base = Uri.parse(baseUrl)
        if (url.scheme != base.scheme || url.host != base.host || url.port != base.port) return null
        val basePath = base.path.orEmpty().trimEnd('/')
        val path = url.path.orEmpty()
        if (!path.startsWith(basePath)) return null
        val rel = path.removePrefix(basePath).removePrefix("/")
        val asset = when {
            rel.isEmpty() || rel == "index.html" -> "web/index.html"
            rel.startsWith("assets/") && rel.split('/').none { it == ".." } -> "web/$rel"
            else -> return null
        }
        return try {
            val body = if (asset == "web/index.html") {
                val html = context.assets.open(asset).use { it.readBytes().decodeToString() }
                ByteArrayInputStream(InternetConfig.injectTweaks(html, PageTweaks.script(context)).toByteArray())
            } else {
                EngineText.open(context, asset)
            }
            val type = mimeType(asset)
            WebResourceResponse(type.substringBefore(';'), if (type.contains("charset")) "utf-8" else null, body)
        } catch (_: IOException) {
            null // si falta algún archivo en el APK, se pide al servidor
        }
    }

    private fun notFound() =
        WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}

/**
 * Al terminar, el motor escribe "OpenSpeedTest™" en el centro del medidor; dentro de la app el
 * centro queda vacío (los resultados están en las tarjetas). Se aplica al servir el archivo desde
 * el APK; el archivo web original no cambia. Si no tiene lo esperado, se sirve sin cambios.
 */
object EngineText {
    private const val ENGINE = "web/assets/js/app-2.5.4.min.js"
    // En el archivo aparece tal cual: fb=Ba+"\u2122" (barra invertida incluida).
    private const val ENGINE_NAME = """fb=Ba+"\u2122""""

    fun open(context: Context, asset: String): InputStream =
        if (asset == ENGINE) {
            val js = context.assets.open(asset).use { it.readBytes().decodeToString() }
            ByteArrayInputStream(patchEngine(js).toByteArray())
        } else {
            context.assets.open(asset)
        }

    fun patchEngine(js: String): String = js.replaceFirst(ENGINE_NAME, "fb=\"\"")
}
