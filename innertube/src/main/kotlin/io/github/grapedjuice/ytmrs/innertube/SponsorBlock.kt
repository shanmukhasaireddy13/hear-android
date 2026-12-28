package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.abs

/** A part of a video to skip, in seconds into it. */
data class Segment(
    val start: Double,
    val end: Double,
    /** Length of the cut it was marked on, in seconds; 0 when unknown. */
    val videoDuration: Double = 0.0,
) {
    /**
     * Whether it was marked on a cut of this length (in seconds). One marked on a longer or
     * shorter upload of the same video would skip the wrong part.
     */
    fun fits(duration: Double): Boolean = videoDuration <= 0.0 || abs(videoDuration - duration) < 3.0
}

/**
 * SponsorBlock (sponsor.ajay.app), with the desktop app's rules (`sponsorblock.rs`): parts of
 * music videos the community marked as not music (talking, skits, a scene before the song
 * starts) or as sponsor and self-promotion breaks. Album songs have none; music videos often do.
 */
class SponsorBlock(private val http: OkHttpClient, private val api: String = API) {
    /**
     * The parts of the video [videoId] to skip, in order. Asked for by the first four digits of
     * the id's SHA-256, so the server never sees which song plays. Each keeps the length of the
     * cut it was marked on: check it with [Segment.fits] against the stream's own length.
     */
    suspend fun segments(videoId: String): List<Segment> {
        val url = "$api/${prefix(videoId)}".toHttpUrl().newBuilder()
            .addQueryParameter("categories", CATEGORIES)
            .addQueryParameter("actionType", "skip")
            .build()
        http.newCall(Request.Builder().url(url).build()).await(TIMEOUT_MS).use { r ->
            // No video with that prefix has any.
            if (r.code == 404) return emptyList()
            if (!r.isSuccessful) throw IOException("SponsorBlock: HTTP ${r.code}")
            return parse(r.body.wholeText(), videoId)
        }
    }

    companion object {
        const val API = "https://sponsor.ajay.app/api/skipSegments"
        private const val CATEGORIES = """["music_offtopic","sponsor","selfpromo","interaction"]"""
        private const val TIMEOUT_MS = 15_000L

        /** What [videoId] is asked for by: the start of its SHA-256, shared with many other videos. */
        fun prefix(videoId: String): String {
            val hash = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
            return "%02x%02x".format(hash[0], hash[1])
        }

        /** The parts to skip in [videoId] out of an answer, which is about every video with its prefix. */
        fun parse(json: String, videoId: String): List<Segment> {
            val videos = try {
                Json.parseToJsonElement(json)
            } catch (e: IllegalArgumentException) {
                throw IOException("SponsorBlock: not JSON", e)
            }
            // A bare word such as "<html>" gets past the reader.
            if (videos !is JsonArray) throw IOException("SponsorBlock: not a list")
            return videos.items.filter { it["videoID"].str == videoId }
                .flatMap { it["segments"].items }
                .filter { it["actionType"].str == "skip" }
                .mapNotNull { s ->
                    val start = s["segment"][0].double ?: return@mapNotNull null
                    val end = s["segment"][1].double ?: return@mapNotNull null
                    Segment(start, end, s["videoDuration"].double ?: 0.0).takeIf { end > start + 0.5 }
                }
                .sortedBy { it.start }
        }
    }
}
