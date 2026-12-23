package com.github.libretube.extensions

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Context.toastFromMainThread(raw: String) {
    val text = com.github.libretube.helpers.VErr.tidy(raw)
    Handler(Looper.getMainLooper()).post {
        // LUMEN TUBIO: the app's own white pill whenever a screen is open
        if (!com.github.libretube.ui.tubio.TToast.show(text)) Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }
}

fun Context.toastFromMainThread(stringId: Int) {
    toastFromMainThread(getString(stringId))
}

suspend fun Context.toastFromMainDispatcher(raw: String, length: Int = Toast.LENGTH_SHORT) {
    val text = com.github.libretube.helpers.VErr.tidy(raw)
    withContext(Dispatchers.Main) {
        if (!com.github.libretube.ui.tubio.TToast.show(text)) Toast.makeText(this@toastFromMainDispatcher, text, length).show()
    }
}

suspend fun Context.toastFromMainDispatcher(stringId: Int, length: Int = Toast.LENGTH_SHORT) {
    toastFromMainDispatcher(getString(stringId), length)
}
