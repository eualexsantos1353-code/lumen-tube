package com.github.libretube.music

import android.graphics.Bitmap
import androidx.lifecycle.MutableLiveData
import com.github.libretube.LibreTubeApp
import com.github.libretube.ui.tubio.tToast
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * VIBE: "Modo festa". While it is on, this phone answers a small page to whoever is on the same Wi-Fi and has the link
 * (it changes every time). The guests can only search and add songs: nothing of the account, no control over the player.
 * Nothing goes through the internet besides the search itself, made by this phone.
 */
object VParty {
    class Added(val who: String, val title: String)
    val changed = MutableLiveData(0)
    private fun bump() = changed.postValue((changed.value ?: 0) + 1)
    @Volatile private var server: ServerSocket? = null
    private var pool: java.util.concurrent.ExecutorService? = null
    @Volatile private var key = ""
    @Volatile var link: String? = null; private set
    val on get() = server != null
    /** song -> who asked for it */
    private val by = ConcurrentHashMap<String, String>()
    @Volatile var added: List<Added> = emptyList(); private set
    private val seen = ConcurrentHashMap<String, Long>()
    /** only what this phone found can be added: a guest never sends a song of its own making */
    private val found = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, Song>() { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Song>?) = size > 600 })
    private val last = ConcurrentHashMap<String, Long>()
    fun guests() = seen.values.count { System.currentTimeMillis() - it < 30_000 }

    /** address of this phone on the Wi-Fi (or on the network it shares) */
    private fun address(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.name.startsWith("rmnet") && !it.name.startsWith("tun") && !it.name.startsWith("ccmni") }
            .sortedByDescending { it.name.startsWith("wlan") }.flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    /** @return why it couldn't start, or null */
    fun start(): String? {
        if (on) return null
        val ip = address() ?: return "Liga o Wi-Fi (ou o roteador do celular) pra começar a festa"
        val s = (8765..8775).firstNotNullOfOrNull { p -> runCatching { ServerSocket(p) }.getOrNull() } ?: return "Não deu pra começar agora. Tenta de novo"
        key = java.security.SecureRandom().let { r -> (1..8).map { "abcdefghjkmnpqrstuvwxyz23456789"[r.nextInt(31)] }.joinToString("") }
        by.clear(); seen.clear(); last.clear(); found.clear(); added = emptyList()
        server = s; link = "http://$ip:${s.localPort}/$key"; val p = Executors.newFixedThreadPool(6); pool = p
        Thread({ while (!s.isClosed) { val c = try { s.accept() } catch (e: Exception) { break }; runCatching { p.execute { runCatching { c.use { serve(it) } } } } } }, "vibe-festa").apply { isDaemon = true }.start()
        bump(); return null
    }
    fun stop() { runCatching { server?.close() }; server = null; link = null; pool?.shutdownNow(); pool = null; bump() }

    fun qr(text: String, px: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, px, px, mapOf(EncodeHintType.MARGIN to 2))
        val a = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        return Bitmap.createBitmap(a, m.width, m.height, Bitmap.Config.ARGB_8888)
    }

    // ---------------- the little server ----------------
    private fun line(i: BufferedInputStream): String { val b = StringBuilder(); while (b.length < 4000) { val c = i.read(); if (c < 0 || c == 10) break; if (c != 13) b.append(c.toChar()) }; return b.toString() }
    private fun Socket.say(code: String, type: String, body: String) {
        val b = body.toByteArray()
        getOutputStream().apply { write("HTTP/1.1 $code\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${b.size}\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n".toByteArray()); write(b); flush() }
    }
    private fun serve(s: Socket) {
        s.soTimeout = 8000; val from = s.inetAddress.hostAddress.orEmpty(); val i = BufferedInputStream(s.getInputStream())
        val first = line(i).split(" "); if (first.size < 2) return
        var origin = ""; var host = ""; var n = 0
        while (n++ < 60) { val h = line(i); if (h.isEmpty()) break; val k = h.substringBefore(":").trim().lowercase(); val v = h.substringAfter(":").trim(); if (k == "origin") origin = v; if (k == "host") host = v }
        val path = first[1].substringBefore("?")
        val q = first[1].substringAfter("?", "").split("&").mapNotNull { p -> p.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0] to runCatching { URLDecoder.decode(it[1], "UTF-8") }.getOrDefault("") } }.toMap()
        if (!(path == "/$key" || path.startsWith("/$key/"))) { s.say("404 Not Found", "text/plain", "Link antigo ou errado. Pede o novo pra quem está tocando."); return }
        seen[from] = System.currentTimeMillis()
        when (path.removePrefix("/$key")) {
            "", "/" -> { s.say("200 OK", "text/html", PAGE.replace("%BASE%", "/$key")); bump() }
            "/estado" -> s.say("200 OK", "application/json", runBlocking { state() }.toString())
            "/busca" -> {
                val w = q["q"].orEmpty().trim().take(80)
                val l = if (w.length < 2 || tooFast("b$from", 350)) emptyList() else runBlocking { kotlinx.coroutines.withTimeoutOrNull(15_000) { runCatching { MApi.songs(w) }.getOrNull() } }.orEmpty().take(20)
                l.forEach { found[it.id] = it }
                val waiting = runBlocking { withContext(Dispatchers.Main) { l.filter { Mus.inQueue(it.id) || Mus.song?.id == it.id }.map { it.id }.toSet() } }
                s.say("200 OK", "application/json", JSONArray(l.map { JSONObject().put("id", it.id).put("t", it.title).put("a", it.artist).put("d", clock(it.sec)).put("c", pic(it)).put("f", it.id in waiting) }).toString())
            }
            "/entrar" -> {
                // only from the page itself: another site open on the guest's phone can't use it
                val ok = first[0] == "POST" && (origin.isEmpty() || origin == "http://$host"); val song = found[q["id"].orEmpty()]
                val name = q["n"].orEmpty().filter { !it.isISOControl() }.trim().take(24).ifEmpty { "Convidado" }
                val msg = if (!ok || song == null) "Procura a música de novo" else if (tooFast("a$from", 1500)) "Calma, uma de cada vez" else if (by.size >= 200) "A fila da festa encheu"
                    else if (runBlocking { withContext(Dispatchers.Main) { Mus.guest(song) } }) { by[song.id] = name; added = (listOf(Added(name, song.title)) + added).take(60); bump(); LibreTubeApp.instance.tToast("$name pôs ${song.title} na fila"); "ok" }
                    else "Essa já está na fila"
                s.say("200 OK", "application/json", JSONObject().put("m", msg).toString())
            }
            else -> s.say("404 Not Found", "text/plain", "")
        }
    }
    private fun tooFast(k: String, ms: Long): Boolean { val now = System.currentTimeMillis(); val b = last.put(k, now) ?: 0L; if (now - b < ms) { last[k] = b; return true }; return false }
    private fun pic(s: Song) = s.art?.takeIf { it.startsWith("https://") }?.replace("=w544-h544", "=w120-h120").orEmpty()
    private suspend fun state(): JSONObject = withContext(Dispatchers.Main) {
        fun o(s: Song) = JSONObject().put("t", s.title).put("a", s.artist).put("c", pic(s)).put("p", by[s.id].orEmpty())
        val now = Mus.song?.takeIf { !Now.pod }
        JSONObject().put("agora", now?.let { o(it) } ?: JSONObject.NULL).put("fila", JSONArray(Mus.queue.drop(Mus.index + 1).take(40).map { o(it) }))
    }

    private val PAGE = """<!doctype html><html lang="pt-BR"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Festa no Vibe</title><style>
*{box-sizing:border-box;margin:0;-webkit-tap-highlight-color:transparent}body{background:#000;color:#fff;font:600 16px/1.35 Nunito,system-ui,sans-serif;padding:22px 18px 60px;max-width:560px;margin:auto}
h1{font-size:28px;font-weight:900;letter-spacing:-.5px}h2{font-size:17px;font-weight:800;margin:26px 0 10px}p,small{color:#a6a6a6}small{display:block;font-size:13px}
input{width:100%;background:#171717;border:1px solid #2a2a2a;color:#fff;border-radius:99px;padding:15px 20px;font:inherit;margin-top:12px;outline:0}input:focus{border-color:#ff453a}
.r{display:flex;align-items:center;gap:12px;padding:8px 0}.r img,.r i{width:50px;height:50px;border-radius:12px;background:#232323;object-fit:cover;flex:none}.r div{flex:1;min-width:0}.r b,.r small{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.r b{display:block;font-weight:700;font-size:15px}
button{flex:none;width:46px;height:46px;border-radius:50%;border:0;background:#ff453a;color:#fff;font:800 24px/1 system-ui}button[disabled]{background:#232323;color:#8a8a8a}.now{background:#171717;border:1px solid #2a2a2a;border-radius:22px;padding:8px 14px;margin-top:16px}
#m{position:fixed;left:50%;bottom:24px;transform:translateX(-50%);background:#fff;color:#000;border-radius:99px;padding:13px 22px;font-weight:800;font-size:14.5px;opacity:0;transition:opacity .2s;pointer-events:none;max-width:88%;text-align:center}
</style></head><body><h1>Festa no Vibe</h1><p>Põe uma música na fila de quem está tocando.</p><div class="now" id="n"></div><input id="who" maxlength="24" placeholder="Seu nome" autocomplete="off"><input id="q" placeholder="Buscar música ou artista" autocomplete="off"><div id="l"></div><h2>A seguir</h2><div id="f"></div><div id="m"></div><script>
var B="%BASE%",E=function(i){return document.getElementById(i)},T,H;try{E("who").value=localStorage.n||""}catch(e){}
E("who").oninput=function(){try{localStorage.n=this.value}catch(e){}};
function row(o,b){var r=document.createElement("div");r.className="r";var p=document.createElement(o.c?"img":"i");if(o.c){p.referrerPolicy="no-referrer";p.src=o.c}var d=document.createElement("div"),t=document.createElement("b"),s=document.createElement("small");t.textContent=o.t;s.textContent=o.a+(o.d?" · "+o.d:"")+(o.p?" · pedida por "+o.p:"");d.append(t,s);r.append(p,d);if(b)r.append(b);return r}
function say(t){E("m").textContent=t;E("m").style.opacity=1;clearTimeout(H);H=setTimeout(function(){E("m").style.opacity=0},2200)}
function state(){fetch(B+"/estado").then(function(r){return r.json()}).then(function(s){E("n").replaceChildren(s.agora?row(s.agora):document.createTextNode("Nada tocando ainda. A primeira música pode ser a sua."));E("f").replaceChildren();if(!s.fila.length){var e=document.createElement("small");e.textContent="Fila vazia";E("f").append(e)}s.fila.forEach(function(o){E("f").append(row(o))})}).catch(function(){E("n").textContent="Sem contato com o celular da festa. Confere se você está no mesmo Wi-Fi."})}
function look(){var q=E("q").value.trim();if(q.length<2){E("l").replaceChildren();return}fetch(B+"/busca?q="+encodeURIComponent(q)).then(function(r){return r.json()}).then(function(a){if(E("q").value.trim()!==q)return;E("l").replaceChildren();if(!a.length){var e=document.createElement("small");e.textContent="Nada encontrado";e.style.padding="12px 0";E("l").append(e)}a.forEach(function(o){var b=document.createElement("button");b.textContent=o.f?"✓":"+";b.disabled=o.f;b.setAttribute("aria-label","Pôr na fila: "+o.t);b.onclick=function(){b.disabled=true;fetch(B+"/entrar?id="+encodeURIComponent(o.id)+"&n="+encodeURIComponent(E("who").value),{method:"POST"}).then(function(r){return r.json()}).then(function(x){if(x.m==="ok"){b.textContent="✓";say("Entrou na fila");state()}else{say(x.m);b.disabled=x.m.indexOf("já está")>0}}).catch(function(){b.disabled=false;say("Não foi. Tenta de novo")})};E("l").append(row(o,b))})}).catch(function(){say("A busca não respondeu")})}
E("q").oninput=function(){clearTimeout(T);T=setTimeout(look,500)};state();setInterval(state,5000);
</script></body></html>"""
}
