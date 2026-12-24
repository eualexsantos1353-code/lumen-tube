package com.github.libretube.ui.tubio

/**
 * VIBE: a video starts by itself as soon as it is opened, with Wi-Fi or mobile data. The only way it stays still is the
 * user touching "Pausar" while it is still loading.
 */
object TPlay {
    @Volatile private var hold = false

    /** the next video opened starts right away (they all do) */
    fun startNext() { hold = false }

    /** called when the user opens a video */
    fun opened() { hold = false }

    /** used once by the player service when it prepares a video: true = the user paused it before it was ready */
    fun consumeHold(): Boolean = hold.also { hold = false }
    val holding get() = hold
    fun release() { hold = false }
    /** the app was rebuilt by Android: the video comes back still, waiting for "Assistir" */
    fun still() { hold = true }
    fun flip() { hold = !hold }

    /** the card that was tapped: its cover and title show up at once, before the page loads */
    @Volatile var item: com.github.libretube.api.obj.StreamItem? = null
}
