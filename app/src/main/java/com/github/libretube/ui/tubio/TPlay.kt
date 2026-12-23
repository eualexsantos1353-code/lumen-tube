package com.github.libretube.ui.tubio

/**
 * LUMEN TUBIO: opening a video shows its cover ready to play; "Assistir" starts it. Everything that isn't a tap on a
 * card (next in the queue in the background, "Continuar", audio only) starts by itself.
 */
object TPlay {
    @Volatile private var hold = false
    @Volatile private var auto = false

    /** the next video opened from a card starts right away */
    fun startNext() { auto = true }

    /** called when the user opens a video */
    fun opened(startsItself: Boolean) { hold = !auto && !startsItself; auto = false }

    /** used once by the player service when it prepares a video: true = stay on the cover */
    fun consumeHold(): Boolean = hold.also { hold = false }
    val holding get() = hold
    fun release() { hold = false }

    /** the card that was tapped: its cover and title show up at once, before the page loads */
    @Volatile var item: com.github.libretube.api.obj.StreamItem? = null
}
