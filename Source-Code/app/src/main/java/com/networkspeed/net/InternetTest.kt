package com.networkspeed.net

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
 * Internet speed test with the same OpenSpeedTest engine and web UI.
 *
 * The repository only ships the local-network version. To test the internet the same page is used
 * (index.html + assets/ bundled in the APK), with the server list pointing to the
 * public speed.cloudflare.com endpoints, which accept requests from any origin (CORS *).
 */
object InternetConfig {
    private const val CLOUDFLARE = "https://speed.cloudflare.com"

    // The engine appends "?n=<random>" to every URL; the "r=" parameter absorbs it.
    // Cloudflare caps each download below 100 MB: 25 MB are requested per connection, in a loop.
    // Ping: empty POST to /__up. Cloudflare answers it in ~3 ms; a 0-byte download (/__down)
    // goes through a program that takes ~19 ms more and that inflated the ping (GET on /__up returns 400).
    // A POST with no body or Content-Type doesn't need a CORS preflight.
    private const val SERVER_LIST = """var openSpeedTestServerList = [
        {"ServerName":"Cloudflare", "Download":"$CLOUDFLARE/__down?bytes=25000000&r=", "Upload":"$CLOUDFLARE/__up?r=", "Ping":"$CLOUDFLARE/__up?r=", "ServerIcon":"DefaultIcon"}
      ];"""

    private val listRegex = Regex("""var openSpeedTestServerList = \[[\s\S]*?];""")
    private val pingFileRegex = Regex("""var pingFile = "[A-Za-z]+";""")
    private val pingMethodRegex = Regex("""var pingMethod = "[A-Za-z]+";""")

    /**
     * Returns index.html with the Cloudflare servers instead of the local-network ones and with
     * [tweaksScript] (see [PageTweaks.script]) injected at the end.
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
     * Styles that must be there from the first frame: the app background (without it, with the system
     * in dark mode the page looks almost black for a moment until the script at the end runs), and the
     * original OpenSpeedTest UI hidden (its drawing, the loading animation and the credits). The
     * script ([PageTweaks]) draws the app's UI on top and moves the original gauge into it.
     * The original drawing isn't removed with display:none: the engine keeps writing to it and the gauge
     * uses its symbols and gradient.
     */
    private const val EARLY_STYLE = "<style>html,body{background-color:#101826!important;overflow:hidden}" +
        "#OpenSpeedtest,#OpenSpeedTest-UI{position:absolute!important;left:0!important;top:0!important;" +
        "width:1px!important;height:1px!important;overflow:hidden!important;opacity:0!important;pointer-events:none!important}" +
        "#loading_app,.Credits{display:none!important}</style>"

    /**
     * Adds the app colors to <head> and [tweaksScript] at the end of the page (also for
     * tests against local servers).
     */
    fun injectTweaks(html: String, tweaksScript: String): String {
        require(html.contains("</body>")) { "index.html: </body> no encontrado" }
        // The colors come from the app's current palette (Material You from Android 12 on).
        val style = PageColors.apply(EARLY_STYLE)
        val script = PageColors.apply(tweaksScript)
        return html.replaceFirst("</head>", "$style\n</head>")
            .replaceFirst("</body>", "<script>$script</script>\n</body>")
    }
}

/**
 * Test UI inside the app (Internet tab and tests between devices), the same on
 * TV and phone; only the layout changes with the orientation:
 *  - landscape: download on the left, the original OpenSpeedTest gauge in the center and upload on
 *    the right; below, ping and jitter, the video qualities and the server;
 *  - portrait: the gauge on top, download and upload side by side below, and the rest the same.
 * The original UI stays hidden (see [InternetConfig.injectTweaks]); the engine keeps writing
 * to it and the results are read from there. The gauge pieces (arc and scale) are moved to the
 * new UI, so the engine animates them as usual.
 *  - In the center of the gauge there's a round button: "Start test", "Stop test" while running
 *    and "Run test again" when finished (the live speed is already shown on the sides). If there was a
 *    network error, it is shown instead of the server. It notifies the app with OSTApp.started() / finished() / stop() /
 *    repeat().
 *  - The qualities (SD, HD, FHD, 2K, 4K and 8K) light up according to the download speed.
 *  - It shows nothing from OpenSpeedTest: the credits are in the About tab.
 * It is defensive: if a server's page is from another version and something is missing, it just ignores it.
 */
object PageTweaks {
    private const val JS_INTERFACE = "OSTApp"
    const val PRESS_ENTER = "document.dispatchEvent(new KeyboardEvent('keypress',{key:'Enter'}))"

    /** Full script with the UI texts in the app's language. */
    fun script(
        startLabel: String,
        stopLabel: String,
        againLabel: String,
        downLabel: String,
        upLabel: String,
        errorLabel: String,
    ): String =
        "window.__ostLabels={start:${jsString(startLabel)},stop:${jsString(stopLabel)},again:${jsString(againLabel)}," +
            "down:${jsString(downLabel)},up:${jsString(upLabel)},error:${jsString(errorLabel)}};$JS"

    fun script(context: Context): String = script(
        context.getString(R.string.start_test_full),
        context.getString(R.string.stop_test),
        context.getString(R.string.run_again),
        context.getString(R.string.label_download),
        context.getString(R.string.label_upload),
        context.getString(R.string.error_title),
    )

    private fun jsString(s: String): String =
        "'" + s.replace("\\", "\\\\").replace("'", "\\'").replace("<", "\\x3c").replace("\n", " ") + "'"

    /**
     * The page notifies the app (always on the main thread): [onStarted] when the test starts,
     * [onFinished] when it ends, [onStop] when "Stop test" is pressed and [onRepeat] when
     * "Run test again" is pressed. The page asks for [labelProvider] ("Server: …") to show it below the ping.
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
            // Called from the JavaScript thread: labelProvider only reads a @Volatile value.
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

    // Sizes: everything is measured in --u (1 % of the gauge width, --g), which adapts to the window: this way
    // the same UI works for TV and phone. Gauge viewBox: the area it takes in the desktop
    // drawing of app.svg (arc, scale and texts), with the arc center at (147.3, 170.5).
    const val JS = """(function(){
if(window.__ostTweaks)return;window.__ostTweaks=true;
var L=window.__ostLabels||{start:'Start',stop:'Stop',again:'Start',down:'Download',up:'Upload',error:'Error'};
var css='#ns{position:fixed;left:0;top:0;right:0;bottom:0;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:calc(var(--u)*7);'
+'color:#F2F5F9;font-family:"Google Sans Flex","Google Sans Text","Google Sans",Roboto,sans-serif;--g:min(38vw,66vh);--u:calc(var(--g)/100);'
+'-webkit-user-select:none;user-select:none;-webkit-tap-highlight-color:transparent}'
+'#ns [hidden]{display:none!important}'
+'.nsMain{display:grid;grid-template-columns:1fr var(--g) 1fr;align-items:center;width:100%}'
+'.nsSide{text-align:center}'
+'.nsNum{font-size:calc(var(--u)*22);font-weight:500;line-height:1}'
+'.nsMbps{font-size:calc(var(--u)*5.5);font-weight:500;margin-top:calc(var(--u)*3)}'
+'.nsLbl{font-size:calc(var(--u)*7);font-weight:500;margin-top:calc(var(--u)*2);text-transform:uppercase}'
+'.nsGauge{position:relative;width:var(--g)}'
+'#nsGauge{display:block;width:100%;height:auto;overflow:visible}'
+'.nsGo{position:absolute;left:50.1%;top:54.6%;width:calc(var(--g)*.46);height:calc(var(--g)*.46);transform:translate(-50%,-50%);margin:0;padding:0 calc(var(--u)*4);'
+'border-radius:50%;border:calc(var(--u)*1.2) solid transparent;background:#3DA6FF;background-clip:padding-box;'
+'color:#101826;font:inherit;font-size:calc(var(--u)*6.4);font-weight:500;line-height:1.2;outline:none;cursor:pointer}'
+'.nsGo:focus{border-color:#F2F5F9}'
+'.nsBot{display:flex;flex-direction:column;align-items:center}'
+'.nsRow{display:flex;justify-content:center;gap:calc(var(--u)*6)}.nsRow+.nsRow{margin-top:calc(var(--u)*4)}'
+'.nsChip{display:inline-flex;align-items:center;gap:calc(var(--u)*2);background:#1B2638;border-radius:calc(var(--u)*2.4);'
+'padding:calc(var(--u)*1.6) calc(var(--u)*3.6);font-size:calc(var(--u)*5);white-space:nowrap}'
+'.nsChip b{font-weight:500;margin-left:calc(var(--u)*1.5)}'
+'.nsIco{width:1.2em;height:1.2em;fill:none;stroke:#3DA6FF;stroke-width:2;stroke-linecap:round;stroke-linejoin:round}'
+'.nsQs{gap:calc(var(--u)*4.5);font-size:calc(var(--u)*4.4);font-weight:500}'
+'.nsQ{display:inline-flex;align-items:center;gap:calc(var(--u)*1.6)}'
+'.nsQ i{width:1em;height:1em;border-radius:50%;background:#24324A;display:inline-block}'
+'.nsQ i.on{background:#4CD08A}'
+'.nsServer{font-size:calc(var(--u)*4);color:#A9B6C8;margin-top:calc(var(--u)*2.5);min-height:1.3em}.nsServer.err{color:#FF6B6B}'
+'@media (orientation:portrait){#ns{--g:min(86vw,48vh)}'
+'.nsMain{grid-template-columns:1fr 1fr;width:var(--g)}'
+'.nsGauge{grid-column:1/3;grid-row:1;margin-bottom:calc(var(--u)*6)}.nsDown{grid-row:2;grid-column:1}.nsUp{grid-row:2;grid-column:2}'
+'.nsNum{font-size:calc(var(--u)*14)}.nsMbps{font-size:calc(var(--u)*4.4);margin-top:calc(var(--u)*2)}.nsLbl{font-size:calc(var(--u)*5)}'
+'.nsRow{gap:calc(var(--u)*4)}.nsChip{font-size:calc(var(--u)*4.4)}.nsQs{gap:calc(var(--u)*3);font-size:calc(var(--u)*3.8)}.nsServer{font-size:calc(var(--u)*3.6)}}'
+'.main-Gaugebg{stroke:#1B2638!important}.oDo-Meter{fill:#A9B6C8!important}'
+'.oDoLive-Speed,.oDoLive-Status{display:none}';
var st=document.createElement('style');st.textContent=css;(document.head||document.documentElement).appendChild(st);
var XL='http://www.w3.org/1999/xlink';
var QUAL=[['SD',3],['HD',5],['FHD',10],['2K',15],['4K',25],['8K',100]];
var autoRun=location.search.toLowerCase().indexOf('run')>=0;
var state=autoRun?'running':'idle';
var moved=false,shown='',notified=false,allDone=false,failed=false,server='',tick=0;
function E(id){return document.getElementById(id);}
function app(m){if(window.OSTApp&&window.OSTApp[m])window.OSTApp[m]();}
function txt(id){var e=E(id);return e?(e.textContent||'').trim():'';}
function num(t){var n=parseFloat(t);return isNaN(n)?null:n;}
function vis(id){var e=E(id);return !!e&&e.style.display==='block';}
function side(cls,id,label){return '<div class="nsSide '+cls+'"><div class="nsNum" id="'+id+'">0.00</div><div class="nsMbps">Mbps</div><div class="nsLbl">'+label+'</div></div>';}
function esc(s){var d=document.createElement('div');d.textContent=s;return d.innerHTML;}
var q='';QUAL.forEach(function(x,i){q+='<span class="nsQ">'+x[0]+'<i id="nsQ'+i+'"></i></span>';});
var ico='<svg class="nsIco" viewBox="0 0 24 24"><path d="';
var ui=document.createElement('div');ui.id='ns';
ui.innerHTML='<div class="nsMain">'+side('nsDown','nsDownV',esc(L.down))
+'<div class="nsGauge"><svg id="nsGauge" viewBox="12 35 270 248"></svg>'
+'<button id="nsGo" class="nsGo" type="button"></button></div>'
+side('nsUp','nsUpV',esc(L.up))+'</div>'
+'<div class="nsBot"><div class="nsRow"><span class="nsChip">'+ico+'M7 20V4M3 8l4-4 4 4M17 4v16M13 16l4 4 4-4"/></svg>Ping<b id="nsPing">0</b>&nbsp;ms</span>'
+'<span class="nsChip">'+ico+'M3 12h4l3-8 4 16 3-8h4"/></svg>Jitter<b id="nsJit">0</b>&nbsp;ms</span></div>'
+'<div class="nsRow"><span class="nsChip nsQs">'+q+'</span></div>'
+'<div class="nsServer" id="nsServer"></div></div>';
document.body.appendChild(ui);
E('nsGo').addEventListener('click',onButton);
// The engine starts with Enter (sent by the app from the remote control) or with this button.
document.addEventListener('keypress',function(e){if(e.key==='Enter')start();},true);
function start(){if(state==='idle'){state='running';render();}}
function onButton(){
if(state==='idle'){document.dispatchEvent(new KeyboardEvent('keypress',{key:'Enter'}));}
else if(state==='running'){if(window.OSTApp)app('stop');else location.replace(location.pathname);}
else{if(window.OSTApp)app('repeat');else location.reload();}}
// Arc and scale from the desktop drawing. The live speed in the center is hidden: it's already shown on the
// sides and would sit behind the button.
function move(){
var g=E('nsGauge'),meter=document.querySelector('#UI-Desk use.oDo-Meter');
var parts=['mainGaugebg-Desk','mainGaugeBlue-Desk','mainGaugeWhite-Desk'].map(E);
if(!g||!meter||!parts[0]||!parts[1]||!parts[2])return false;
parts.concat([meter]).forEach(function(e){g.appendChild(e);});
return true;}
// The engine writes "All done" several times when closing the test: it is cleared as soon as it appears and
// the finish is remembered.
var watched=false;
function watch(){var s=E('oDoLiveStatus');if(!s||!window.MutationObserver)return!!s;
new MutationObserver(function(){if((s.textContent||'').indexOf('All done')>=0){allDone=true;s.textContent='';}})
.observe(s,{childList:true,characterData:true,subtree:true});return true;}
function render(){
var b=E('nsGo');b.textContent=state==='idle'?L.start:state==='running'?L.stop:L.again;
var sv=E('nsServer');sv.textContent=failed?L.error:server;sv.className=failed?'nsServer err':'nsServer';}
// On touch screens focus isn't given in code: the highlight would stay stuck without using the remote.
var TOUCH=!!(window.matchMedia&&window.matchMedia('(pointer:coarse)').matches);
function focusButton(){if(!TOUCH)E('nsGo').focus();}
// Focus set before the page has it isn't drawn: it is set again when the app gives it focus.
window.addEventListener('focus',focusButton);
function update(){
var live=num(txt('oDoLiveSpeed')),stt=txt('oDoLiveStatus');
var ph=stt.indexOf('Milliseconds')>=0?'ping':vis('downSymbolDesk')?'down':vis('upSymbolDesk')?'up':'';
var run=state==='running';
var dRes=num(txt('downResult')),uRes=num(txt('upRestxt'));
E('nsDownV').textContent=dRes!==null?txt('downResult'):(run&&ph==='down'&&live!==null?txt('oDoLiveSpeed'):'0.00');
E('nsUpV').textContent=uRes!==null?txt('upRestxt'):(run&&ph==='up'&&live!==null?txt('oDoLiveSpeed'):'0.00');
var p=txt('pingResult'),j=txt('jitterDesk');
E('nsPing').textContent=num(p)!==null?p:'0';E('nsJit').textContent=num(j)!==null?j:'0';
var d=dRes!==null?dRes:(run&&ph==='down'&&live!==null?live:0);
QUAL.forEach(function(x,i){E('nsQ'+i).className=d>=x[1]?'on':'';});}
render();
setInterval(function(){
tick++;
if(tick%5===1)document.querySelectorAll('a').forEach(function(a){a.removeAttribute('href');a.removeAttributeNS(XL,'href');a.removeAttribute('target');a.setAttribute('tabindex','-1');});
if(!moved)moved=move();
if(!watched)watched=watch();
if(!server&&window.OSTApp&&window.OSTApp.serverLabel){server=String(window.OSTApp.serverLabel());render();}
var s=E('oDoLiveStatus');var t=s?(s.textContent||''):'';
if(state==='idle'&&t)start();
if(t.indexOf('All done')>=0){allDone=true;s.textContent='';t='';}
if(state!=='done'&&(allDone||t.indexOf('Check your network')>=0)){failed=!allDone;state='done';render();app('finished');}
if(state==='running'&&!notified){notified=true;app('started');}
update();
if(shown!==state){shown=state;focusButton();}
},100);
})();"""
}

/**
 * Serves the web UI bundled in the APK under its own https origin (the domain Android reserves
 * for this), without an HTTP server: the WebView requests the files and they are answered from assets/.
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
     * Test against a network server: its address ([baseUrl]) is loaded, but the page
     * (index.html) and its files (assets/) are answered from the APK, so the UI is
     * always the same as the Internet tab's. Everything else (/downloading, /upload) goes to the
     * real server, from its own origin: no CORS problems.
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
            null // if a file is missing from the APK, it is requested from the server
        }
    }

    private fun notFound() =
        WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}

/**
 * When finished, the engine writes "OpenSpeedTest™" in the center of the gauge; inside the app the
 * center stays empty (the results are in the cards). Applied when serving the file from
 * the APK; the original web file doesn't change. If it doesn't contain what's expected, it is served unchanged.
 */
object EngineText {
    private const val ENGINE = "web/assets/js/app-2.5.4.min.js"
    // It appears in the file as is: fb=Ba+"\u2122" (backslash included).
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
