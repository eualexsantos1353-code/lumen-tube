package com.github.libretube.ui.tubio

import android.app.Activity
import com.github.libretube.enums.PlaylistType
import com.github.libretube.enums.WatchHistoryStatus
import com.github.libretube.api.PlaylistsHelper
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.NavigationHelper
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.TubioAccount
import com.github.libretube.helpers.TubioStats
import com.github.libretube.repo.UserDataRepositoryHelper
import com.github.libretube.ui.views.TubioYearGrid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** the list sheets of "Eu" */
object TLists {
    fun history(a: Activity) {
        TState.scope.launch {
            val items = withContext(Dispatchers.IO) {
                runCatching { UserDataRepositoryHelper.userDataRepository.getWatchHistory(60, null, WatchHistoryStatus.ALL).first.map { it.video } }.getOrDefault(emptyList())
            }
            if (!(a.isFinishing || a.isDestroyed)) TListSheet(a, "Histórico", "Nada aqui ainda", "O que você assistir aparece aqui.").show(items)
        }
    }

    /** two parts, never mixed: a like given here stays on this phone, the ones of the account are only read */
    fun liked(a: Activity) {
        TState.scope.launch {
            val mine = runCatching { TState.likedVideos() }.getOrDefault(emptyList())
            if (a.isFinishing || a.isDestroyed) return@launch
            val sheet = TSheet(a)
            sheet.title("Vídeos curtidos")
            fun head(t: String, n: Int) = sheet.body.put(a.tText(if (n > 0) "$t · $n" else t, 18f, 900).apply { padDp(22, 14, 22, 8) }, MATCH)
            fun note(t: String) = a.tText(t, 13.5f, 500, T.MUT, lineHeight = 1.45f).apply { padDp(22, 4, 22, 14) }
            fun rows(box: android.widget.LinearLayout, l: List<com.github.libretube.api.obj.StreamItem>) = l.forEach { i ->
                box.addView(TNextItem(a).apply { bind(i) { sheet.dismiss(); a.openVideo(i) } }, android.widget.LinearLayout.LayoutParams(MATCH, WRAP))
            }
            head("Neste celular", mine.size)
            if (mine.isEmpty()) sheet.body.put(note("Curte um vídeo no Vibe e ele aparece aqui."), MATCH) else rows(sheet.body, mine)
            val online = TubioAccount.isLoggedIn || TDemo.on
            val box = a.col()
            if (online) { head("Da sua conta", 0); box.put(note("Buscando na sua conta…"), MATCH); sheet.body.put(box, MATCH) }
            sheet.show()
            if (!online) return@launch
            val got = runCatching { if (TDemo.on) { kotlinx.coroutines.delay(700); TDemo.recs().drop(3).take(3) } else TubioAccount.likedVideos() }
            if (!sheet.isShowing) return@launch
            box.removeAllViews()
            val l = got.getOrDefault(emptyList()).take(200)
            if (l.isEmpty()) box.put(note(reason("os curtidos", got.exceptionOrNull())), MATCH) else rows(box, l)
        }
    }

    private fun reason(what: String, e: Throwable?) =
        if (e != null) "Não deu pra ler $what da conta agora (" + (e.message ?: e.javaClass.simpleName).take(80) + ")" else "O YouTube não devolveu nada em $what desta conta."

    private var accountLists: List<TubioAccount.AccountPlaylist> = emptyList()

    /** the numbers of "Eu": the same lists the screens open, whole. null = not known, and then no number is written */
    var countLists: Int? = null; private set
    var countLiked: String? = null; private set
    private var countedAt = 0L
    suspend fun count(a: Activity) {
        val now = System.currentTimeMillis(); val online = TubioAccount.isLoggedIn || TDemo.on
        val later = a.getString(com.github.libretube.R.string.tubio_watch_later)
        val local = withContext(Dispatchers.IO) { runCatching { PlaylistsHelper.getPlaylists() }.getOrNull() }?.filter { it.name != later && it.name != "Vídeos curtidos" }
        val mine = tTry { TState.likedVideos() }.getOrNull()
        if (online && now - countedAt > 5 * 60_000L) {
            tTry { if (TDemo.on) TDemo.playlists() else TubioAccount.accountPlaylists() }.onSuccess { accountLists = it; listsRead = true }
            tTry { if (TDemo.on) TDemo.recs().drop(3).take(3) else TubioAccount.likedVideos() }.onSuccess { l -> accountLiked = l.mapNotNull { it.url?.toID() }.toSet().takeIf { it.isNotEmpty() }; likedCut = TubioAccount.cut }
            if (listsRead && accountLiked != null) countedAt = now
        }
        // "Assistir depois" is one of the lines of that screen
        countLists = if (local == null || online && !listsRead) null else 1 + accountLists.size + local.count { l -> accountLists.none { it.title == l.name } }
        val ids = mine?.mapNotNull { it.url?.toID() }?.toSet()
        countLiked = if (ids == null || online && accountLiked == null) null else (ids + accountLiked.orEmpty()).size.let { n -> if (n == 0) null else (if (likedCut) "mais de " else "") + if (n == 1) "1 vídeo" else "$n vídeos" }
    }
    private var listsRead = false; private var accountLiked: Set<String>? = null; private var likedCut = false

    /** the list of playlists: "Assistir depois" is the first line, then the ones of the account (read now) and of this phone */
    fun playlists(a: Activity) {
        TState.scope.launch {
            val saved = runCatching { TState.savedVideos(a) }.getOrDefault(emptyList())
            val later = a.getString(com.github.libretube.R.string.tubio_watch_later)
            val local = withContext(Dispatchers.IO) { runCatching { PlaylistsHelper.getPlaylists() }.getOrDefault(emptyList()) }
                .filter { it.name != later && it.name != "Vídeos curtidos" }
            if (a.isFinishing || a.isDestroyed) return@launch
            val sheet = TSheet(a); sheet.title("Suas playlists")
            val online = TubioAccount.isLoggedIn || TDemo.on
            fun draw(account: List<TubioAccount.AccountPlaylist>, note: String) {
                val box = sheet.body; box.removeAllViews()
                box.put(row(a, "Assistir depois", if (online) "Deste celular e da sua conta" else if (saved.isEmpty()) "Nada salvo ainda" else "${saved.size} vídeo(s) · neste celular", saved.firstOrNull()?.thumbnail) { sheet.dismissNow(); laterList(a, saved) }, MATCH)
                val names = account.map { it.title }.toSet()
                account.forEach { p ->
                    box.put(row(a, p.title, p.sub.ifEmpty { "Da sua conta" }, p.thumb) { sheet.dismissNow(); accountList(a, p, local.firstOrNull { it.name == p.title }?.id) }, MATCH)
                }
                local.filter { it.name !in names }.forEach { p ->
                    box.put(row(a, p.name.orEmpty(), "${p.videos} vídeo(s) · neste celular", p.thumbnail) { sheet.dismissNow(); NavigationHelper.navigatePlaylist(a, p.id, PlaylistType.PRIVATE) }, MATCH)
                }
                if (note.isNotEmpty()) box.put(a.tText(note, 13.5f, 500, T.MUT).apply { padDp(22, 10, 22, 10) }, MATCH)
            }
            draw(accountLists, if (online && accountLists.isEmpty()) "Buscando na sua conta…" else "")
            sheet.show()
            if (!online) return@launch
            val got = runCatching { if (TDemo.on) TDemo.playlists() else TubioAccount.accountPlaylists() }
            got.getOrNull()?.let { accountLists = it; listsRead = true }
            if (!sheet.isShowing) return@launch
            draw(accountLists, when {
                got.isFailure -> "Não deu pra ler as playlists da conta agora (" + (got.exceptionOrNull()?.message ?: "sem resposta").take(80) + ")"
                accountLists.isEmpty() -> "O YouTube não devolveu nenhuma playlist desta conta."
                else -> ""
            })
        }
    }

    /** what was saved here and, when signed in, on the TV or in the official app; closing it goes back to the list */
    private fun laterList(a: Activity, saved: List<com.github.libretube.api.obj.StreamItem>) {
        val sheet = TListSheet(a, "Assistir depois", "Nada aqui ainda", "Toca no + num vídeo pra salvar aqui.").apply { inOrder = true }
        val online = TubioAccount.isLoggedIn || TDemo.on
        val note = a.tText("Buscando o Assistir depois da sua conta…", 13.5f, 500, T.MUT, lineHeight = 1.45f).apply { padDp(22, 8, 22, 0) }
        sheet.show(saved, if (online) listOf(note) else emptyList())
        if (!online) return
        TState.scope.launch {
            val got = runCatching { if (TDemo.on) TDemo.recs().takeLast(2) else TubioAccount.watchLater() }
            if (!sheet.isShowing) return@launch
            val account = got.getOrDefault(emptyList())
            if (account.isEmpty()) note.text = reason("o Assistir depois", got.exceptionOrNull()) else sheet.show((account + saved).distinctBy { it.url?.toID() })
        }
    }

    /** one playlist of the account, plus what was added to its copy on this phone */
    private fun accountList(a: Activity, p: TubioAccount.AccountPlaylist, localId: String?) {
        if (a.isFinishing || a.isDestroyed) return
        val sheet = TListSheet(a, p.title, "Carregando…", "Buscando na sua conta").apply { inOrder = true }.show(emptyList())
        TState.scope.launch {
            val got = runCatching { if (TDemo.on) TDemo.recs().take(4) else TubioAccount.playlistVideos(p.browseId) }
            val mine = if (localId == null) emptyList() else withContext(Dispatchers.IO) {
                runCatching { PlaylistsHelper.getPlaylist(localId, PlaylistType.PRIVATE).relatedStreams }.getOrDefault(emptyList())
            }
            if (!sheet.isShowing) return@launch
            val all = (got.getOrDefault(emptyList()) + mine).distinctBy { it.url?.toID() }
            sheet.whenEmpty(if (got.isFailure) "Não deu pra abrir agora" else "Playlist vazia", got.exceptionOrNull()?.message?.take(80).orEmpty())
            sheet.show(all)
        }
    }

    private fun row(a: Activity, name: String, sub: String, thumb: String?, act: () -> Unit) = a.row {
        padDp(20, 10, 20, 10)
        val th = TThumb(context, 9f / 16f, 12f)
        ImageHelper.loadImage(thumb, th.image)
        put(th, 96, r = 14)
        put(context.col {
            put(context.tText(name, 16f, 700, lines = 2), MATCH)
            put(context.tText(sub, 13f, 500, T.MUT, 1), MATCH, t = 3)
        }, weight = 1f)
        put(context.tIcon("chev", 20f, T.MUT2), 20, 20, l = 8)
        tap { act() }
    }

    fun screenTime(a: Activity) {
        val y = TubioStats.year()
        TSheet(a).apply {
            title("Seu tempo de tela")
            body.put(a.tText("Hoje: " + today(), 19f, 800), l = 22, t = 4)
            body.put(a.tText("Vídeo, música e podcast no Vibe, neste celular", 13.5f, 500, T.MUT), l = 22, t = 6)
            body.put(a.row {
                background = shape(T.PANEL, dp(24).toFloat(), dp(1), T.LINE); padDp(6, 20, 6, 20)
                listOf(TubioStats.text(y.seconds, true) to "no ano", y.activeDays.toString() to "dias ativos", y.streak.toString() to "dias seguidos").forEachIndexed { i, (n, l) ->
                    if (i > 0) put(android.view.View(a).apply { setBackgroundColor(T.LINE) }, 1, 44)
                    put(statCell(a, n, l), weight = 1f)
                }
            }, MATCH, l = 20, t = 18, r = 20)
            body.put(TubioYearGrid(a, null).also { it.refresh() }, MATCH, l = 20, t = 22, r = 20)
            show()
        }
    }

    fun statCell(c: android.content.Context, n: String, label: String) = c.col {
        gravity = android.view.Gravity.CENTER_HORIZONTAL
        put(c.tText(n, 25f, 900, lines = 1, tracking = -0.3f))
        put(c.tText(label, 13f, 600, T.MUT, 1), t = 4)
    }

    fun today(): String {
        return TubioStats.text(TubioStats.all()[java.time.LocalDate.now()] ?: 0)
    }
}
