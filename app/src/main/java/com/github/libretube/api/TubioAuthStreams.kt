package com.github.libretube.api

import com.github.libretube.api.obj.PipedStream
import com.github.libretube.api.obj.PreviewFrames
import com.github.libretube.api.obj.Streams
import com.github.libretube.helpers.TubioAccount
import org.json.JSONArray
import org.json.JSONObject

/**
 * LUMEN TUBIO: builds the player's [Streams] from the signed-in TV answer (see [TubioAccount.tvPlayer]).
 * Used first when "Tocar com a sua conta" is on; the anonymous NewPipe engine stays as the fallback.
 */
object TubioAuthStreams {

    private fun range(o: JSONObject?, key: String): Int? = o?.optString(key)?.toIntOrNull()

    private fun toStream(videoId: String, f: JSONObject, sabr: Boolean = false): PipedStream? {
        // with SABR the formats have no links: the player asks the SABR server by itag instead
        val url = if (sabr) null else (TubioAccount.deobfuscate(videoId, f) ?: return null)
        val mime = f.optString("mimeType") // video/mp4; codecs="avc1.640028"
        val baseMime = mime.substringBefore(";").trim()
        val codec = Regex("codecs=\"([^\"]+)\"").find(mime)?.groupValues?.get(1)
        val isVideo = baseMime.startsWith("video")
        val format = when {
            baseMime.endsWith("webm") -> if (isVideo) "WEBM" else "WEBMA_OPUS"
            isVideo -> "MPEG_4"
            else -> "M4A"
        }
        val init = f.optJSONObject("initRange")
        val index = f.optJSONObject("indexRange")
        val track = f.optJSONObject("audioTrack")
        return PipedStream(
            url = url,
            format = format,
            quality = if (isVideo) f.optString("qualityLabel").ifEmpty { "${f.optInt("height")}p" }
                else "${f.optInt("averageBitrate", f.optInt("bitrate"))} bits",
            mimeType = baseMime,
            codec = codec,
            videoOnly = isVideo,
            bitrate = f.optInt("bitrate"),
            initStart = range(init, "start"),
            initEnd = range(init, "end"),
            indexStart = range(index, "start"),
            indexEnd = range(index, "end"),
            width = if (isVideo) f.optInt("width") else null,
            height = if (isVideo) f.optInt("height") else null,
            fps = if (isVideo) f.optInt("fps") else null,
            durationMs = f.optString("approxDurationMs").toLongOrNull(),
            contentLength = f.optString("contentLength").toLongOrNull() ?: -1,
            itag = f.optInt("itag"),
            lastModified = f.optString("lastModified").toLongOrNull(),
            xtags = f.optString("xtags").ifEmpty { null },
            audioTrackName = track?.optString("displayName"),
            audioTrackId = track?.optString("id"),
            audioTrackType = if (track?.optBoolean("audioIsDefault") == true) "ORIGINAL" else null,
            isDrc = f.optBoolean("isDrc")
        )
    }

    /** the small pictures of the whole video (the ones of the progress line), as the player answer describes them */
    private fun frames(res: JSONObject, seconds: Long): List<PreviewFrames> = runCatching {
        val spec = res.optJSONObject("storyboards")?.optJSONObject("playerStoryboardSpecRenderer")?.optString("spec").orEmpty()
        val parts = spec.split("|"); if (parts.size < 2) return emptyList()
        parts.drop(1).mapIndexedNotNull { level, p ->
            val f = p.split("#"); if (f.size < 8) return@mapIndexedNotNull null
            val count = f[2].toInt(); val cols = f[3].toInt(); val rows = f[4].toInt(); if (count < 1 || cols < 1 || rows < 1) return@mapIndexedNotNull null
            val each = f[5].toLong().takeIf { it > 0 } ?: (seconds * 1000 / count).coerceAtLeast(1)
            val url = parts[0].replace("\$L", "$level").replace("\$N", f[6]) + "&sigh=" + f[7]
            PreviewFrames((0 until (count + cols * rows - 1) / (cols * rows)).map { url.replace("\$M", "$it") }, f[0].toInt(), f[1].toInt(), count, each, cols, rows)
        }
    }.getOrDefault(emptyList())

    /** a live stream that only comes piece by piece: mp4 picture and sound, asked for by [com.github.libretube.player.VLive] */
    private fun pieces(videoId: String, res: JSONObject, formats: JSONArray): Streams {
        val list = (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }
        val all = list.mapNotNull { toStream(videoId, it, true) }.filter { it.itag != null && it.itag !in 597..600 }
        val video = all.filter { it.mimeType == "video/mp4" && it.codec?.startsWith("avc1") == true && (it.height ?: 0) > 0 }
        val audio = all.filter { it.mimeType == "audio/mp4" && it.codec?.startsWith("mp4a") == true }
        if (video.isEmpty() || audio.isEmpty()) error("ao vivo sem mp4: " + all.map { it.mimeType + " " + it.codec?.substringBefore(".") }.distinct().joinToString(","))
        val d = res.optJSONObject("videoDetails") ?: JSONObject(); val thumbs = d.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val oe = if (d.optString("title").isEmpty()) TubioAccount.oembed(videoId) else null
        return Streams(
            title = d.optString("title").ifEmpty { oe?.optString("title").orEmpty() }, description = d.optString("shortDescription"),
            uploader = d.optString("author").ifEmpty { oe?.optString("author_name").orEmpty() }, uploaderUrl = d.optString("channelId").ifEmpty { null },
            thumbnailUrl = thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url") ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            category = "", uploaderVerified = false, duration = -1, views = d.optString("viewCount").toLongOrNull() ?: 0, livestream = true,
            videoStreams = video, audioStreams = audio, serverAbrStreamingUrl = TubioAccount.sabrUrl(res) ?: error("ao vivo sem endereço"), videoPlaybackUstreamerConfig = TubioAccount.ustreamerConfig(res),
            liveSeconds = list.firstNotNullOfOrNull { f -> f.optDouble("targetDurationSec", 0.0).takeIf { it > 0 } }?.let { Math.ceil(it).toInt() } ?: 5
        )
    }

    /**
     * Streams from the account answer. [base] (NewPipe metadata, when it loaded) keeps the title, description,
     * related videos, chapters, subtitles…; without it the TV "videoDetails" fill the basics.
     */
    fun streams(videoId: String, base: Streams?, links: Boolean = false): Streams {
        val res = TubioAccount.tvPlayer(videoId, links)
        val data = res.optJSONObject("streamingData") ?: error("no streamingData")
        val formats = data.optJSONArray("adaptiveFormats") ?: JSONArray()
        if (res.optBoolean("_tubioPieces")) return pieces(videoId, res, formats)
        val hasLinks = (0 until formats.length()).any { i ->
            formats.optJSONObject(i)?.let { it.has("url") || it.has("signatureCipher") || it.has("cipher") } == true
        }
        val sabrUrl = if (hasLinks) null else TubioAccount.sabrUrl(res)
        val sabrConfig = if (hasLinks) null else TubioAccount.ustreamerConfig(res)
        val sabr = sabrUrl != null && sabrConfig != null
        val all = (0 until formats.length()).mapNotNull { i -> formats.optJSONObject(i)
            // YouTube refuses SABR requests for these ultra-low formats
            ?.takeIf { !sabr || it.optInt("itag") !in 597..600 }?.let { toStream(videoId, it, sabr) } }
        val video = all.filter { it.videoOnly == true && (sabr || it.initEnd != null) && it.itag != null && (!sabr || it.lastModified != null) }
        val audio = all.filter { it.videoOnly == false && (sabr || it.initEnd != null) && it.itag != null && (!sabr || it.lastModified != null) }
        val hls = data.optString("hlsManifestUrl").ifEmpty { null }
        val list = data.optString("dashManifestUrl").ifEmpty { null }
        if (video.isEmpty() && hls == null && list == null) error("no playable formats")
        if (sabr) TubioAccount.sabrTvVideos.add(videoId) else TubioAccount.sabrTvVideos.remove(videoId)

        if (base != null) {
            return base.copy(videoStreams = video, audioStreams = audio, hls = hls ?: base.hls, dash = null,
                serverAbrStreamingUrl = sabrUrl, videoPlaybackUstreamerConfig = sabrConfig)
        }
        val d = res.optJSONObject("videoDetails") ?: JSONObject()
        val thumbs = d.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val thumb = thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url")
            ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        val live = res.optBoolean("_tubioLive") || d.optBoolean("isLive") || d.optBoolean("isLiveContent") && (hls != null || list != null) && video.isEmpty()
        // TV answers sometimes come without details: fill title/channel from oEmbed
        val oe = if (d.optString("title").isEmpty()) TubioAccount.oembed(videoId) else null
        return Streams(
            title = d.optString("title").ifEmpty { oe?.optString("title").orEmpty() },
            description = d.optString("shortDescription"),
            uploader = d.optString("author").ifEmpty { oe?.optString("author_name").orEmpty() },
            uploaderUrl = d.optString("channelId").ifEmpty { null }
                ?: oe?.optString("author_url")?.substringAfterLast("/")?.takeIf { it.startsWith("UC") },
            thumbnailUrl = thumb,
            category = "",
            uploaderVerified = false,
            duration = if (live) -1 else d.optString("lengthSeconds").toLongOrNull()
                ?: all.mapNotNull { it.durationMs }.maxOrNull()?.div(1000) ?: 0,
            views = d.optString("viewCount").toLongOrNull() ?: 0,
            hls = hls,
            dash = list,
            previewFrames = frames(res, d.optString("lengthSeconds").toLongOrNull() ?: 0),
            audioStreams = audio,
            videoStreams = video,
            livestream = live,
            serverAbrStreamingUrl = sabrUrl,
            videoPlaybackUstreamerConfig = sabrConfig
        )
    }
}
