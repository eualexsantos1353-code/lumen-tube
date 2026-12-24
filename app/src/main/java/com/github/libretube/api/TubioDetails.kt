package com.github.libretube.api

import com.github.libretube.api.obj.ChapterSegment
import com.github.libretube.api.obj.Streams
import com.github.libretube.helpers.TubioAccount
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * LUMEN TUBIO: likes, subscribers, full description, date and chapters of a video that plays through the account.
 * The player answer of the TV app doesn't bring them; the watch page data ("next") does, without any login.
 * Asked in Portuguese; [com.github.libretube.util.YtPt] leaves the numbers and dates readable. Titles are never taken from here.
 */
object TubioDetails {
    class Details(
        val likes: Long, val subscribers: Long, val views: Long, val description: String, val uploadedMs: Long,
        val avatar: String?, val channel: String?, val channelId: String?, val verified: Boolean, val chapters: List<ChapterSegment>
    )

    fun load(videoId: String): Details? {
        val res = TubioAccount.webNext(videoId)
        val primary = find(res, "videoPrimaryInfoRenderer")
        val secondary = find(res, "videoSecondaryInfoRenderer")
        if (primary == null && secondary == null) return null
        val owner = find(secondary, "videoOwnerRenderer")
        val likeText = likeCount(primary)
        return Details(
            likes = likeText,
            subscribers = number(text(owner?.optJSONObject("subscriberCountText"))) ?: -1,
            views = number(text(find(primary, "videoViewCountRenderer")?.optJSONObject("viewCount"))) ?: -1,
            description = secondary?.optJSONObject("attributedDescription")?.optString("content").orEmpty()
                .ifEmpty { text(secondary?.optJSONObject("description")) },
            uploadedMs = date(text(primary?.optJSONObject("dateText"))),
            avatar = owner?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")?.let { it.optJSONObject(it.length() - 1)?.optString("url") }
                ?.let { if (it.startsWith("//")) "https:$it" else it }?.takeIf { it.isNotEmpty() },
            channel = text(owner?.optJSONObject("title")).ifEmpty { null },
            channelId = find(owner, "browseEndpoint")?.optString("browseId")?.takeIf { it.startsWith("UC") },
            verified = owner?.optJSONArray("badges")?.toString()?.contains("VERIFIED") == true,
            chapters = chapters(res)
        )
    }

    /** adds what is missing in [s] (never replaces something that already came) */
    fun fill(s: Streams, d: Details): Streams = s.copy(
        description = d.description.takeIf { it.length > s.description.length } ?: s.description,
        uploaded = s.uploaded ?: d.uploadedMs.takeIf { it > 0 },
        uploader = s.uploader.ifEmpty { d.channel.orEmpty() },
        uploaderUrl = s.uploaderUrl ?: d.channelId,
        uploaderAvatar = s.uploaderAvatar ?: d.avatar,
        uploaderVerified = s.uploaderVerified || d.verified,
        uploaderSubscriberCount = s.uploaderSubscriberCount.takeIf { it > 0 } ?: d.subscribers,
        likes = s.likes.takeIf { it > 0 } ?: d.likes,
        views = s.views.takeIf { it > 0 } ?: d.views.coerceAtLeast(0),
        chapters = s.chapters.ifEmpty { d.chapters }
    )

    private fun likeCount(primary: JSONObject?): Long {
        val like = find(primary, "likeButtonViewModel") ?: find(primary, "segmentedLikeDislikeButtonRenderer") ?: return -1
        // "like this video along with 12,345 other people" is exact; the button itself only says "12K"
        val all = like.toString()
        Regex("along with ([\\d,.]+) other").find(all)?.let { m -> m.groupValues[1].filter { it.isDigit() }.toLongOrNull()?.let { return it } }
        return find(like, "buttonViewModel")?.optString("title")?.let { number(it) } ?: -1
    }

    private fun chapters(res: JSONObject): List<ChapterSegment> {
        val out = LinkedHashMap<Long, ChapterSegment>()
        walk(res.opt("engagementPanels")) { key, o ->
            if (key == "macroMarkersListItemRenderer") {
                val start = find(o.optJSONObject("onTap"), "watchEndpoint")?.optLong("startTimeSeconds", -1) ?: -1
                val title = text(o.optJSONObject("title"))
                if (start >= 0 && title.isNotEmpty()) {
                    val th = o.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                    out.putIfAbsent(start, ChapterSegment(title = title, image = th?.optJSONObject(th.length() - 1)?.optString("url").orEmpty(), start = start))
                }
            }
        }
        return out.values.sortedBy { it.start }.takeIf { it.size > 1 }.orEmpty()
    }

    private fun walk(node: Any?, visit: (String, JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> node.keys().forEach { k -> node.optJSONObject(k)?.let { visit(k, it) }; walk(node.opt(k), visit) }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), visit)
        }
    }

    private fun find(node: Any?, key: String): JSONObject? {
        when (node) {
            is JSONObject -> {
                node.optJSONObject(key)?.let { return it }
                for (k in node.keys()) find(node.opt(k), key)?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) find(node.opt(i), key)?.let { return it }
        }
        return null
    }

    fun text(o: JSONObject?): String {
        if (o == null) return ""
        o.optString("simpleText").takeIf { it.isNotEmpty() }?.let { return it }
        val runs = o.optJSONArray("runs") ?: return ""
        return (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }
    }

    /** "1.2M subscribers", "12,345 views", "987"; also "7,1 mil", "2 mi", if YouTube answers in Portuguese */
    fun number(t: String): Long? {
        Regex("([\\d.,]+)\\s*(mil|mi|bi)\\b", RegexOption.IGNORE_CASE).find(t)?.let { p ->
            val v = p.groupValues[1].replace(".", "").replace(",", ".").toDoubleOrNull() ?: return null
            return (v * when (p.groupValues[2].lowercase()) { "mil" -> 1e3; "mi" -> 1e6; else -> 1e9 }).toLong()
        }
        val m = Regex("([\\d.,]+)\\s*([KMB])?\\b", RegexOption.IGNORE_CASE).find(t) ?: return null
        val unit = m.groupValues[2].uppercase()
        return if (unit.isEmpty()) m.groupValues[1].filter { it.isDigit() }.toLongOrNull()
        else (m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null).let { (it * when (unit) { "K" -> 1e3; "M" -> 1e6; else -> 1e9 }).toLong() }
    }

    /** "Dec 12, 2024", also inside "Premiered Dec 12, 2024"; "Premiered 3 hours ago" for what just came out */
    fun date(t: String): Long {
        Regex("(\\d+) (minute|hour|day)s? ago").find(t)?.let { a ->
            return System.currentTimeMillis() - a.groupValues[1].toLong() * when (a.groupValues[2]) { "minute" -> 60_000L; "hour" -> 3_600_000L; else -> 86_400_000L }
        }
        val m = Regex("([A-Z][a-z]{2}) (\\d{1,2}), (\\d{4})").find(t) ?: return 0
        return runCatching {
            LocalDate.parse(m.value, DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrDefault(0)
    }
}
