package com.github.libretube.util

import com.github.libretube.api.obj.Segment
import com.github.libretube.enums.SbSkipOptions
import com.github.libretube.helpers.PreferenceHelper

/** VIBE: "Pular trechos": what is done with each kind of part that the community of SponsorBlock marks */
object VSkip {
    class Kind(val key: String, val name: String, val sub: String, val color: Int, val first: SbSkipOptions)
    private fun c(v: Long) = v.toInt()
    val kinds = listOf(
        Kind("sponsor", "Patrocínio", "Quando param pra anunciar um produto", c(0xFF39D353), SbSkipOptions.AUTOMATIC),
        Kind("selfpromo", "Divulgação própria", "Curso, loja ou outro canal da pessoa", c(0xFFFFD60A), SbSkipOptions.MANUAL),
        Kind("interaction", "Pedido de curtida e inscrição", "", c(0xFFC65BFF), SbSkipOptions.AUTOMATIC),
        Kind("intro", "Abertura", "Vinheta sem conteúdo", c(0xFF30D5FF), SbSkipOptions.OFF),
        Kind("outro", "Encerramento", "Créditos e telas finais", c(0xFF4A7DFF), SbSkipOptions.MANUAL),
        Kind("preview", "Resumo ou prévia", "O que já passou ou ainda vai passar", c(0xFFFF9F0A), SbSkipOptions.OFF),
        Kind("filler", "Enrolação", "Piada ou assunto fora do tema", c(0xFFA98BFF), SbSkipOptions.OFF),
        Kind("music_offtopic", "Parte sem música", "Só em clipes", c(0xFFFF7AB6), SbSkipOptions.MANUAL))
    fun of(key: String) = kinds.firstOrNull { it.key == key }

    @Volatile private var kept: Map<String, SbSkipOptions>? = null
    /** every kind, also the ones to leave alone */
    val config: Map<String, SbSkipOptions> get() = kept ?: read().also { kept = it }
    private fun read(): Map<String, SbSkipOptions> {
        // the single switch of before, turned off, means "nothing" for every kind
        if (!PreferenceHelper.getBoolean("sb_enabled_key", true)) {
            kinds.forEach { PreferenceHelper.putString("${it.key}_category", SbSkipOptions.OFF.name) }
            PreferenceHelper.putBoolean("sb_enabled_key", true)
        }
        return kinds.associate { k -> k.key to (runCatching { SbSkipOptions.valueOf(PreferenceHelper.getString("vibe_skip_${k.key}", PreferenceHelper.getString("${k.key}_category", k.first.name)).uppercase()) }.getOrNull() ?: k.first) }
    }
    /** 0 Pular, 1 Botão, 2 Não fazer nada */
    fun mode(key: String) = when (config[key]) { SbSkipOptions.AUTOMATIC, SbSkipOptions.AUTOMATIC_ONCE -> 0; SbSkipOptions.MANUAL -> 1; else -> 2 }
    fun mode(key: String, m: Int) { PreferenceHelper.putString("vibe_skip_$key", listOf(SbSkipOptions.AUTOMATIC, SbSkipOptions.MANUAL, SbSkipOptions.OFF)[m].name); kept = null }

    // ---- what the service has just jumped, for the "Voltar" on the screen
    /** the part that the user went back to: it plays until it ends */
    @Volatile var hold: String? = null
    @Volatile var last: Segment? = null; private set
    @Volatile private var lastAt = 0L
    fun jumped(s: Segment) { last = s; lastAt = System.currentTimeMillis() }
    /** what was jumped in the last 5 seconds */
    fun fresh(): Segment? = last?.takeIf { System.currentTimeMillis() - lastAt < 5_000 }
    fun forget() { last = null }
    fun reset() { last = null; hold = null }
    /** the coloured marks of a video: only the kinds that do something */
    fun marks(l: List<Segment>) = l.filter { it.actionType == "skip" && (config[it.category] ?: SbSkipOptions.OFF) != SbSkipOptions.OFF }
}
