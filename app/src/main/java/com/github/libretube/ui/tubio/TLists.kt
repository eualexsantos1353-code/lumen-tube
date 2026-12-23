package com.github.libretube.ui.tubio

import android.app.Activity
import com.github.libretube.enums.PlaylistType
import com.github.libretube.enums.WatchHistoryStatus
import com.github.libretube.api.PlaylistsHelper
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.NavigationHelper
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

    /** "Assistir depois" first (as in the prototype), then the other playlists of the user */
    fun playlists(a: Activity) {
        TState.scope.launch {
            val items = runCatching { TState.savedVideos(a) }.getOrDefault(emptyList())
            val later = a.getString(com.github.libretube.R.string.tubio_watch_later)
            val others = withContext(Dispatchers.IO) { runCatching { PlaylistsHelper.getPlaylists() }.getOrDefault(emptyList()) }
                .filter { it.name != later && it.name != "Vídeos curtidos" }
            if (a.isFinishing || a.isDestroyed) return@launch
            val sheet = TListSheet(a, "Assistir depois", "Nada aqui ainda", "Toca no + num vídeo pra salvar aqui.")
            val extra = mutableListOf<android.view.View>()
            if (others.isNotEmpty()) {
                extra += a.tText("Suas playlists", 18f, 900).apply { padDp(22, 24, 22, 8) }
                others.forEach { p ->
                    extra += a.row {
                        padDp(20, 10, 20, 10)
                        val th = TThumb(context, 9f / 16f, 12f)
                        ImageHelper.loadImage(p.thumbnail, th.image)
                        put(th, 96, r = 14)
                        put(context.col {
                            put(context.tText(p.name.orEmpty(), 16f, 700, lines = 2), MATCH)
                            put(context.tText("${p.videos} vídeo(s)", 13f, 500, T.MUT), MATCH, t = 3)
                        }, weight = 1f)
                        put(context.tIcon("chev", 20f, T.MUT2), 20, 20, l = 8)
                        tap { sheet.dismissNow(); NavigationHelper.navigatePlaylist(a, p.id, PlaylistType.PRIVATE) }
                    }
                }
            }
            sheet.show(items, extra)
        }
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
