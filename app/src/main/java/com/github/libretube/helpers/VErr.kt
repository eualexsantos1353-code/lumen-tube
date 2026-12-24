package com.github.libretube.helpers

import com.github.libretube.LibreTubeApp

/** VIBE: every failure in simple Portuguese. The technical reason only goes to the phone's log, never to the screen. */
object VErr {
    private val net get() = NetworkHelper.isNetworkAvailable(LibreTubeApp.instance)

    /** why a video didn't open */
    fun video(raw: String?, live: Boolean = false): String {
        val t = raw.orEmpty().lowercase()
        return when {
            !net -> "Você está sem internet agora."
            "private" in t || "privado" in t -> "Esse vídeo é privado."
            "members-only" in t || "members only" in t || "membros" in t -> "Esse vídeo é só pra membros do canal."
            "copyright" in t || "removed" in t || "removido" in t || "terminated" in t -> "Esse vídeo saiu do YouTube."
            "country" in t || "region" in t || "geo" in t -> "Esse vídeo não está liberado no Brasil."
            "premiere" in t || "will begin" in t || "live_stream_offline" in t || "estreia" in t -> "Ainda não começou. Tenta de novo na hora."
            "age" in t.split(Regex("[^a-z]+")) -> "Esse vídeo tem restrição de idade e não abriu."
            "ao vivo parou" in t && "terminou" in t.substringBefore("|") -> "Esse ao vivo terminou."
            "ao vivo parou" in t -> "O ao vivo parou de chegar. Toca em tentar de novo."
            live -> "Esse ao vivo não abriu agora. Tenta de novo daqui a pouco."
            "login_required" in t || "not a bot" in t || "sign in" in t -> "O YouTube segurou esse vídeo por enquanto. Espera um pouco e tenta de novo."
            else -> "Esse vídeo não abriu agora. Tenta de novo."
        }
    }
    /** what we need to find the cause, for the user to paste to us: no links, no keys, nothing of the account */
    fun report(raw: String?, videoId: String?): String {
        val clean = raw.orEmpty().replace(Regex("https?://\\S+"), "[link]").replace(Regex("(?i)bearer\\s+\\S+|ya29\\S+|\\S+@\\S+\\.\\S+"), "[oculto]").replace(Regex("(?=[A-Za-z0-9_\\-]*[a-z])(?=[A-Za-z0-9_\\-]*[0-9])[A-Za-z0-9_\\-]{25,}"), "[oculto]")
        return "Vibe ${com.github.libretube.BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · vídeo ${videoId.orEmpty()}\n" + clean.take(1200)
    }
    /** anything else that went wrong */
    fun plain(raw: String? = null): String = if (!net) "Você está sem internet agora." else "Não deu certo agora. Tenta de novo daqui a pouco."

    private val tech = Regex("https?://|exception|\\berror\\b|\\bfailed\\b|\\bHTTP \\d|\\bnull\\b|unable to|timeout|\\[[A-Za-z/]+]|LOGIN_|\\bconta: |java\\.|\\bthe\\b.*\\b(is|was)\\b", RegexOption.IGNORE_CASE)
    /** the last filter of every message: something written for programmers never reaches the user */
    fun tidy(text: String): String = if (text.isBlank() || tech.containsMatchIn(text)) { android.util.Log.w("Vibe", "aviso trocado: ${text.replace(Regex("https?://\\S+"), "[link]").take(200)}"); plain() } else text
}
