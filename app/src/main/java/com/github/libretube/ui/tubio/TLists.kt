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

    fun liked(a: Activity) {
        TState.scope.launch {
            val items = runCatching { TState.likedVideos() }.getOrDefault(emptyList())
            if (!(a.isFinishing || a.isDestroyed)) TListSheet(a, "Vídeos curtidos", "Nada aqui ainda", "Curte um vídeo e ele aparece aqui.").show(items)
        }
    }

    private var accountLists: List<TubioAccount.AccountPlaylist> = emptyList()

    /** "Assistir depois" first (as in the prototype), then the playlists of the account (read now) and of this phone */
    fun playlists(a: Activity) {
        TState.scope.launch {
            val saved = runCatching { TState.savedVideos(a) }.getOrDefault(emptyList())
            val later = a.getString(com.github.libretube.R.string.tubio_watch_later)
            val local = withContext(Dispatchers.IO) { runCatching { PlaylistsHelper.getPlaylists() }.getOrDefault(emptyList()) }
                .filter { it.name != later && it.name != "Vídeos curtidos" }
            if (a.isFinishing || a.isDestroyed) return@launch
            val sheet = TListSheet(a, "Assistir depois", "Nada aqui ainda", "Toca no + num vídeo pra salvar aqui.")
            val box = a.col()
            fun draw(account: List<TubioAccount.AccountPlaylist>, note: String) {
                box.removeAllViews()
                val names = account.map { it.title }.toSet()
                val mine = local.filter { it.name !in names }
                if (account.isEmpty() && mine.isEmpty() && note.isEmpty()) return
                box.put(a.tText("Suas playlists", 18f, 900).apply { padDp(22, 24, 22, 8) }, MATCH)
                account.forEach { p ->
                    box.put(row(a, p.title, p.sub.ifEmpty { "Da sua conta" }, p.thumb) {
                        sheet.dismissNow(); accountList(a, p, local.firstOrNull { it.name == p.title }?.id)
                    }, MATCH)
                }
                mine.forEach { p ->
                    box.put(row(a, p.name.orEmpty(), "${p.videos} vídeo(s) · neste celular", p.thumbnail) {
                        sheet.dismissNow(); NavigationHelper.navigatePlaylist(a, p.id, PlaylistType.PRIVATE)
                    }, MATCH)
                }
                if (note.isNotEmpty()) box.put(a.tText(note, 13.5f, 500, T.MUT).apply { padDp(22, 10, 22, 10) }, MATCH)
            }
            val online = TubioAccount.isLoggedIn || TDemo.on
            draw(accountLists, if (online && accountLists.isEmpty()) "Buscando na sua conta…" else "")
            sheet.show(saved, listOf(box))
            if (!online) return@launch
            val got = runCatching { if (TDemo.on) TDemo.playlists() else TubioAccount.accountPlaylists() }
            got.getOrNull()?.let { accountLists = it }
            if (!sheet.isShowing) return@launch
            draw(accountLists, when {
                got.isFailure -> "Não deu pra ler as playlists da conta agora (" + (got.exceptionOrNull()?.message ?: "sem resposta").take(80) + ")"
                accountLists.isEmpty() -> "O YouTube não devolveu nenhuma playlist desta conta."
                else -> ""
            })
            if (TDemo.on) return@launch
            // what was saved for later on the TV or in the official app
            val have = saved.mapNotNull { it.url?.toID() }.toSet()
            val more = runCatching { TubioAccount.watchLater() }.getOrDefault(emptyList()).filter { it.url?.toID() !in have }
            if (more.isNotEmpty() && sheet.isShowing) sheet.show(saved + more, listOf(box))
        }
    }

    /** one playlist of the account, plus what was added to its copy on this phone */
    private fun accountList(a: Activity, p: TubioAccount.AccountPlaylist, localId: String?) {
        if (a.isFinishing || a.isDestroyed) return
        val sheet = TListSheet(a, p.title, "Carregando…", "Buscando na sua conta").show(emptyList())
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
            body.put(a.tText("Tempo assistido neste celular", 13.5f, 500, T.MUT), l = 22, t = 6)
            body.put(a.row {
                background = shape(T.PANEL, dp(24).toFloat(), dp(1), T.LINE); padDp(6, 20, 6, 20)
                listOf("${y.hours} h" to "no ano", y.activeDays.toString() to "dias ativos", y.streak.toString() to "dias seguidos").forEachIndexed { i, (n, l) ->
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
        val s = TubioStats.days()[java.time.LocalDate.now()] ?: 0
        return if (s >= 3600) "${s / 3600}h ${s % 3600 / 60}min" else "${s / 60}min"
    }
}
