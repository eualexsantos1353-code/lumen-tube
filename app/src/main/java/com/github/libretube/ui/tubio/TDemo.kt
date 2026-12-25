package com.github.libretube.ui.tubio

import android.content.Context
import com.github.libretube.BuildConfig
import com.github.libretube.api.obj.Comment
import com.github.libretube.api.obj.CommentsPage
import com.github.libretube.api.obj.ContentItem
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.api.obj.Streams
import com.github.libretube.api.obj.WatchHistoryEntryMetadata
import com.github.libretube.constants.PreferenceKeys
import com.github.libretube.db.DatabaseHolder.Database
import com.github.libretube.db.obj.LocalSubscription
import com.github.libretube.helpers.PreferenceHelper
import com.github.libretube.helpers.TubioStats
import com.github.libretube.repo.UserDataRepositoryHelper

/**
 * LUMEN TUBIO: example content for the screenshots taken by the test build on GitHub (no account, no network).
 * Only exists in debug builds: in the real app [on] is the constant false and all of this is removed.
 */
object TDemo {
    @JvmField var enabled = false
    @JvmField var empty = false
    val on: Boolean get() = BuildConfig.DEBUG && enabled

    /** tests: the music comes from a pretend site that fails on purpose */
    @Volatile var site: String? = null
    val quiet get() = on && site == null
    /** the small pictures of the pretend clip, for the loop to be chosen */
    fun clip(): Streams? = site?.takeIf { it.endsWith("clip.mp4") }?.let { u -> streams("demo0000002").copy(previewFrames = listOf(com.github.libretube.api.obj.PreviewFrames((0..2).map { u.replace("clip.mp4", "sb$it.jpg") }, 160, 90, 60, 2000, 5, 5))) }
    private const val H = 3_600_000L
    private const val D = 24 * H
    private val ch = listOf("Play DMF" to 6_200_000L, "Tips Official" to 12_800_000L, "Canal da Maria" to 4_300_000L, "Rito Riba" to 7_100_000L,
        "Jakov Jozin" to 1_400_000L, "Gameplay do Lezin" to 892_000L, "PapoCast" to 2_700_000L, "Vibe Notícias" to 5_100_000L)

    private fun cid(i: Int) = "UCdemo%018d".format(i)
    private fun img(kind: String, n: Int) = "file:///android_asset/demo/$kind$n.jpg"

    private class V(val t: String, val c: Int, val cat: String, val sec: Long, val views: Long, val ago: Long, val live: Boolean = false, val short: Boolean = false)
    private val v = listOf(
        V("Rito Riba — sessão acústica", 3, "Ao vivo", 364, 2_800_000, 14 * D),
        V("Dilruba Dilnasheen", 0, "Música", 178, 12_000_000, 61 * D),
        V("Dai Dai", 0, "Música", 167, 420_000, H + H / 2),
        V("Testei o controle novo no PS4 — vale a pena? (review completo)", 5, "Jogos", 767, 318_000, 5 * H),
        V("Resumo do dia: o que mudou e o que vem por aí", 7, "Notícias", 495, 1_200_000, 3 * H),
        V("Apni Bhi Zindagi (vídeo oficial)", 1, "Música", 222, 18_000_000, 8 * D),
        V("Canção de Natal em família", 2, "Música", 243, 1_100_000_000, 15 * 366 * D),
        V("Platinei o jogo depois de 80 horas — o troféu mais difícil", 5, "Jogos", 908, 764_000, 4 * D),
        V("Ao vivo: show acústico e pedidos da galera", 3, "Ao vivo", -1, 24_000, 0, live = true),
        V("PapoCast #142 — a história por trás dos grandes álbuns", 6, "Podcasts", 6500, 96_000, 2 * D),
        V("Noite de Festa (Ao Vivo)", 1, "Ao vivo", 252, 3_100_000, 3 * D),
        V("Jantar completo em 20 minutos com o que tem em casa", 6, "Podcasts", 572, 2_300_000, 8 * D),
        V("Dai Dai — o refrão que grudou", 0, "Shorts", 31, 2_100_000, D, short = true),
        V("O truque do controle que ninguém mostra", 5, "Shorts", 42, 890_000, 2 * D, short = true),
        V("Natal em 15 segundos", 2, "Shorts", 15, 5_400_000, 3 * D, short = true),
        V("O troféu que quase me fez desistir", 5, "Shorts", 58, 1_300_000, 4 * D, short = true)
    )

    private fun id(i: Int) = "demo%07d".format(i)
    private fun item(i: Int) = v[i].let { x ->
        StreamItem(url = id(i), type = "stream", title = x.t, thumbnail = img(if (x.short) "p" else "t", i % 12), uploaderName = ch[x.c].first,
            uploaderUrl = cid(x.c), uploaderAvatar = img("a", x.c), duration = x.sec, views = x.views, uploaderVerified = true,
            uploaded = System.currentTimeMillis() - x.ago, isShort = x.short)
    }
    private val videos get() = v.indices.filter { !v[it].short }

    fun recs() = listOf(0, 1, 2, 3, 4, 5, 6, 7).map(::item)
    fun category(label: String) = when (label) {
        "Em alta" -> listOf(2, 4, 3, 5, 6, 7, 9, 10, 11, 1, 0).map(::item)
        "Podcasts" -> if (empty) emptyList() else videos.filter { v[it].cat == label }.map(::item)
        else -> videos.filter { v[it].cat == label }.map(::item)
    }
    fun search(q: String): List<ContentItem> = videos.filter { q.lowercase() in (v[it].t + " " + ch[v[it].c].first).lowercase() }.map { item(it) }.map {
        ContentItem(url = it.url!!, type = "stream", thumbnail = it.thumbnail!!, title = it.title, uploaderUrl = it.uploaderUrl, uploaderAvatar = it.uploaderAvatar,
            duration = it.duration!!, views = it.views!!, uploaderName = it.uploaderName, uploaded = it.uploaded)
    }

    fun lives() = listOf(item(3).copy(url = "demo0000098", title = "Programa de esporte ao vivo de teste", duration = -1, views = null, uploaded = 0, uploaderName = item(3).uploaderName + " · 12 mil assistindo"))
    private var turn = 0
    /** behaves like the real app with mobile data */
    @Volatile var strict = false
    private const val HOUSE = "How to build a small wooden house in the forest"
    /** 096: YouTube translated the title of the list; 095: the same, but the original can't be checked; 094: Brazilian video whose page comes in English */
    fun card(id: String) = when (id.takeLast(3)) { "096", "095", "097" -> "Como construir uma casinha de madeira no meio da floresta"; "094" -> "O dia em que a gente construiu uma casa de madeira"; else -> null }?.let { item(3).copy(url = id, title = it) }
    fun original(id: String): String? = when (id.takeLast(3)) { "095" -> null; "094" -> "O dia em que a gente construiu uma casa de madeira"; "096", "097" -> HOUSE; else -> null }
    fun crowd(id: String): String? = when (id.takeLast(3)) { "004" -> "O que mudou hoje e o que vem amanhã";  "002" -> "Clipe de Dai Dai: a dança da praia"; "096" -> "How a small house is built from fallen trees"; "003" -> "Testei o controle por 80 horas: o que melhorou"; else -> null }
    fun segments() = listOf(Triple("sponsor", 14f, 60f), Triple("selfpromo", 90f, 160f), Triple("interaction", 200f, 230f), Triple("outro", 860f, 905f)).map { (k, a, b) -> com.github.libretube.api.obj.Segment(uuid = k, actionType = "skip", category = k, locked = 0, segment = listOf(a, b), videoDuration = 910.0, votes = 1) }
    fun streams(videoId: String): Streams {
        site?.takeIf { it.startsWith("sabr:") && videoId.startsWith("demom") }?.let { u -> return Streams(title = "Música de teste", description = "", uploader = "Teste", uploaderUrl = "", uploaderAvatar = "", thumbnailUrl = "", category = "", uploaderVerified = false, duration = 120,
            serverAbrStreamingUrl = u.substring(5) + "/sabr?x=${++turn}&v=$videoId", videoPlaybackUstreamerConfig = "QUJD", videoStreams = emptyList(),
            audioStreams = listOf(com.github.libretube.api.obj.PipedStream(itag = 140, mimeType = "audio/mp4", codec = "mp4a.40.2", bitrate = 128_000, lastModified = 1L, quality = "128", format = "M4A"))).also { com.github.libretube.helpers.TubioAccount.sabrTvVideos.run { if (turn == 1) add(videoId) else remove(videoId) } } }
        if (videoId.takeLast(3) in listOf("094", "095", "096", "097")) { strict = videoId.endsWith("097"); return streams("demo0000099").apply { title = HOUSE } }
        val i = videoId.removePrefix("demo").toIntOrNull()?.coerceIn(v.indices) ?: 1
        val x = item(i)
        // a pretend SABR server on the test computer
        if (videoId.endsWith("098")) return Streams(title = "Ao vivo de teste", description = "Teste", uploader = x.uploaderName!!, uploaderUrl = x.uploaderUrl, uploaderAvatar = x.uploaderAvatar, thumbnailUrl = x.thumbnail!!, category = "", uploaderVerified = true, duration = -1, livestream = true,
            serverAbrStreamingUrl = "http://10.0.2.2:8099/sabr?x=${++turn}", videoPlaybackUstreamerConfig = "QUJD", liveSeconds = 2,
            videoStreams = listOf(com.github.libretube.api.obj.PipedStream(itag = 136, mimeType = "video/mp4", codec = "avc1.4d401f", width = 1280, height = 720, fps = 30, bitrate = 1_500_000), com.github.libretube.api.obj.PipedStream(itag = 134, mimeType = "video/mp4", codec = "avc1.4d401e", width = 640, height = 360, fps = 30, bitrate = 400_000)),
            audioStreams = listOf(com.github.libretube.api.obj.PipedStream(itag = 140, mimeType = "audio/mp4", codec = "mp4a.40.2", bitrate = 128_000)))
        if (videoId.endsWith("099")) return Streams(title = "How to build a small wooden house in the forest", description = "In this video I show every step of the work, from the first tree to the roof.<br><br>#house #wood #forest<br>Se inscreve no canal e ativa o sininho pra não perder nada<br>0:00 The beginning<br>1:10 Cutting the wood<br>Music: Satinder Sartaaj<br>I spent forty days alone in the mountains and every single tool was made by hand.<br>Follow me: <a href=\"https://example.com\">https://example.com</a>",
            uploaded = x.uploaded, uploader = x.uploaderName!!, uploaderUrl = x.uploaderUrl, uploaderAvatar = x.uploaderAvatar, thumbnailUrl = x.thumbnail!!, category = "", uploaderVerified = true, duration = 300, views = 1000, likes = 10, uploaderSubscriberCount = 10,
            hls = "asset:///demo/none.m3u8", chapters = listOf("The beginning" to 0L, "Cutting the wood" to 70L).map { com.github.libretube.api.obj.ChapterSegment(it.first, x.thumbnail!!, it.second) }, relatedStreams = emptyList())
        return Streams(
            title = x.title!!, description = "Clipe oficial, com Rito Riba. Toque em baixar para assistir sem internet.\n\n0:00 Começo\n1:10 Refrão\n2:20 Final\n\nMais em https://example.com",
            uploaded = x.uploaded, uploader = x.uploaderName!!, uploaderUrl = x.uploaderUrl, uploaderAvatar = x.uploaderAvatar, thumbnailUrl = x.thumbnail!!,
            category = "", uploaderVerified = true, duration = x.duration!!, views = x.views!!, likes = 628_000, uploaderSubscriberCount = ch[v[i].c].second,
            hls = "asset:///demo/none.m3u8", chapters = listOf("Começo" to 0L, "Refrão" to 70L, "Final" to 140L).map { com.github.libretube.api.obj.ChapterSegment(it.first, x.thumbnail!!, it.second) }, relatedStreams = listOf(5, 6, 2, 3, 4, 7, 9).filter { it != i }.map(::item)
        )
    }

    fun channel(id: com.github.libretube.obj.ChannelIdentifier): com.github.libretube.api.obj.Channel {
        val i = Regex("UCdemo(\\d+)").find(id.toString())?.groupValues?.get(1)?.toInt() ?: 3
        val l = v.indices.filter { v[it].c == i }.map(::item).ifEmpty { recs() }
        return com.github.libretube.api.obj.Channel(cid(i), ch[i].first, img("a", i), img("t", i), "Clipes oficiais, sessões ao vivo e os maiores sucessos, um atrás do outro. Vídeo novo toda semana.", null, ch[i].second, true, l,
            listOf(com.github.libretube.api.obj.ChannelTab("videos", "x"), com.github.libretube.api.obj.ChannelTab("shorts", "y")))
    }

    fun comments() = CommentsPage(comments = listOf(
        Comment("@marina.souza", "1", "Esse refrão não sai da cabeça, já voltei umas cinco vezes.", "há 2 horas", commentorUrl = "", hearted = false, likeCount = 1200, pinned = false, thumbnail = img("a", 2), verified = false, replyCount = 12),
        Comment("@emily.carter", "3", "I have watched this video ten times and I still find something new every single day.", "há 3 horas", commentorUrl = "", hearted = false, likeCount = 97, pinned = false, thumbnail = img("a", 3), verified = false, replyCount = 0),
        Comment("@lucia.ferrer", "4", "Qué trabajo tan bonito, me encantaría vivir en una casa como esta con mi familia.", "há 4 horas", commentorUrl = "", hearted = false, likeCount = 61, pinned = false, thumbnail = img("a", 5), verified = false, replyCount = 0),
        Comment("@rafaelcostabr", "2", "A qualidade do clipe tá absurda.", "há 5 horas", commentorUrl = "", hearted = false, likeCount = 843, pinned = false, thumbnail = img("a", 4), verified = false, replyCount = 0)
    ), commentCount = 1284)

    fun feed(): List<StreamItem> = if (empty) emptyList() else v.indices.map(::item).sortedByDescending { it.uploaded }

    suspend fun playlists(): List<com.github.libretube.helpers.TubioAccount.AccountPlaylist> {
        kotlinx.coroutines.delay(900)
        return if (empty) emptyList() else listOf("Pra treinar" to 2, "Louvores" to 5, "Receitas da semana" to 7).map { (n, i) ->
            com.github.libretube.helpers.TubioAccount.AccountPlaylist("VLdemo$i", n, item(i).thumbnail, "${i + 9} vídeos")
        }
    }

    /** fills the test phone's database once */
    suspend fun seed(c: Context, withLibrary: Boolean) {
        PreferenceHelper.putBoolean(PreferenceKeys.WELCOME_ACTIVITY_FINISHED, true)
        PreferenceHelper.putLong("tubio_bell_seen", System.currentTimeMillis() - 6 * H)
        ch.forEachIndexed { i, (n, s) ->
            runCatching { Database.localSubscriptionDao().insert(LocalSubscription(cid(i), n, img("a", i), true)) }
            if (i != 4 && i != 6) TSubs.learn(cid(i), s) // these two show what is known without the count
        }
        val repo = UserDataRepositoryHelper.userDataRepository
        listOf(6 to .24, 1 to .48, 3 to .35).reversed().forEachIndexed { k, (i, f) ->
            val pos = (v[i].sec * f * 1000).toLong()
            runCatching {
                repo.addToWatchHistory(item(i).toWatchHistoryEntry(pos))
                repo.updateWatchHistoryEntry(WatchHistoryEntryMetadata(videoId = id(i), addedDate = System.currentTimeMillis() - (3 - k) * 1000L, finished = false, positionMillis = pos))
            }
        }
        TubioStats.addSeconds(8040)
        // one channel without a known count, to show "Último vídeo há X"
        empty = !withLibrary
        if (withLibrary) {
            runCatching {
                val f = java.io.File(c.filesDir, "demo.mp4")
                if (!f.exists()) c.assets.open("demo/v.mp4").use { i -> f.outputStream().use { i.copyTo(it) } }
                val x = item(3)
                Database.downloadDao().insertDownload(com.github.libretube.db.obj.Download(x.url!!, x.title!!, "", x.uploaderName!!, x.duration, null, java.io.File(c.filesDir, "demo.jpg").also { t -> c.assets.open("demo/t3.jpg").use { i -> t.outputStream().use { i.copyTo(it) } } }.toPath(), x.uploaderUrl, x.views!!))
                if (Database.downloadDao().findById(x.url!!)?.downloadItems.isNullOrEmpty()) Database.downloadDao().insertDownloadItem(
                    com.github.libretube.db.obj.DownloadItem(type = com.github.libretube.enums.FileType.VIDEO, videoId = x.url!!, fileName = "demo.mp4", path = f.toPath(), format = "MP4", quality = "720p", downloadSize = f.length()))
            }
            runCatching {
                listOf(5, 7).forEach { n -> val y = item(n); val g = java.io.File(c.filesDir, "demo$n.mp4"); c.assets.open("demo/v.mp4").use { i -> g.outputStream().use { i.copyTo(it) } }
                    if (Database.downloadDao().findById(y.url!!) != null) return@forEach
                    Database.downloadDao().insertDownload(com.github.libretube.db.obj.Download(y.url!!, y.title!!, "", y.uploaderName!!, y.duration, null, java.io.File(c.filesDir, "demo$n.jpg").also { t -> c.assets.open("demo/t$n.jpg").use { i -> t.outputStream().use { i.copyTo(it) } } }.toPath(), y.uploaderUrl))
                    Database.downloadDao().insertDownloadItem(com.github.libretube.db.obj.DownloadItem(type = com.github.libretube.enums.FileType.VIDEO, videoId = y.url!!, fileName = "demo$n.mp4", path = g.toPath(), format = "MP4", quality = "720p", downloadSize = g.length())) }
                val e = com.github.libretube.music.PDemo.all[0]; c.assets.open("demo/v.mp4").use { i -> com.github.libretube.music.PLib.fileOf(e.id).outputStream().use { i.copyTo(it) } }
                if (e.id !in com.github.libretube.music.PLib.downloads && !com.github.libretube.music.VClean.hidden(e.id)) com.github.libretube.music.PLib.give(com.github.libretube.music.PDown(e, ok = true))
            }
            runCatching {
                listOf(5, 9).forEach { com.github.libretube.helpers.TubioWatchLater.add(c, item(it)) }
                TState.likedId(true)?.let { com.github.libretube.api.PlaylistsHelper.addToPlaylist(it, item(1)) }
            }
        }
    }
}
