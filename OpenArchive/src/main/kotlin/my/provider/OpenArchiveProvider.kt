package my.provider

import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.toNewSearchResponseList
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import org.jsoup.Jsoup

/**
 * Open Archive — Internet Archive (archive.org) ka public-domain catalog.
 *
 * Features:
 *  - 6 curated home rows (feature films, silent films, animation, classic TV, sci-fi, horror)
 *  - Paginated home + search
 *  - Multi-video items automatically series/episodes ban jate hain
 *  - Quality detection (height field / filename)
 *  - Subtitles (.srt / .vtt) attach
 */
class OpenArchiveProvider : MainAPI() {

    override var mainUrl = "https://archive.org"
    override var name = "Open Archive"
    override var lang = "en"

    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)
    override val hasMainPage = true

    // Archive.org rate-limit friendly: rows ek ke baad ek load hongi.
    override var sequentialMainPage = true
    override var sequentialMainPageDelay = 150L

    override val mainPage = listOf(
        MainPageData("Feature Films", "collection:feature_films", false),
        MainPageData("Silent Films", "collection:silent_films", false),
        MainPageData("Animation", "collection:animationandcartoons", false),
        MainPageData("Classic TV", "collection:classic_tv", false),
        MainPageData("Sci-Fi", "subject:\"science fiction\"", false),
        MainPageData("Horror", "subject:horror", false),
    )

    override suspend fun getMainPage(
        page: Int,
        request: MainPageRequest,
    ): HomePageResponse {
        val result = searchArchive(
            query = "mediatype:movies AND (${request.data})",
            page = page,
        )
        return newHomePageResponse(
            listOf(HomePageList(request.name, result.items, false)),
            result.hasNext,
        )
    }

    override suspend fun search(query: String): List<SearchResponse>? {
        return searchArchive("mediatype:movies AND title:($query)", 1).items
    }

    override suspend fun search(query: String, page: Int): SearchResponseList? {
        val result = searchArchive("mediatype:movies AND title:($query)", page)
        return result.items.toNewSearchResponseList(result.hasNext)
    }

    // ---------- home / search ----------

    private suspend fun searchArchive(query: String, page: Int): SearchPage {
        val url = "$mainUrl/advancedsearch.php" +
                "?q=${query.encodeUtf8()}" +
                "&fl[]=identifier&fl[]=title&fl[]=year" +
                "&rows=$PAGE_SIZE&page=$page&output=json"

        val parsed = tryParseJson<SearchResult>(app.get(url).text)
            ?: return SearchPage(emptyList(), false)

        val docs = parsed.response?.docs.orEmpty()
        val total = parsed.response?.numFound ?: 0

        val items = docs.mapNotNull { doc ->
            val id = doc.identifier ?: return@mapNotNull null
            newMovieSearchResponse(
                doc.title.textValue() ?: id,
                "$mainUrl/details/$id",
                TvType.Movie,
            ) {
                posterUrl = "$mainUrl/services/img/$id"
                year = doc.year.intValue()
            }
        }

        return SearchPage(items, page * PAGE_SIZE < total)
    }

    // ---------- details ----------

    override suspend fun load(url: String): LoadResponse {
        val id = url.substringAfterLast("/")
        val meta = fetchMeta(id)

        val title = meta.metadata?.title.textValue() ?: id
        val description = meta.metadata?.description.textValue()
        val year = meta.metadata?.year.intValue()
        val videos = meta.videoFiles()

        return if (videos.size <= 1) {
            newMovieLoadResponse(title, url, TvType.Movie, id) {
                posterUrl = "$mainUrl/services/img/$id"
                plot = description?.let { Jsoup.parse(it).text() }
                this.year = year
                tags = meta.metadata?.subject.textList()
            }
        } else {
            val episodes = videos
                .map { file ->
                    val fileName = file.name.orEmpty()
                    val info = episodeInfo(fileName)
                    newEpisode("$id|$fileName") {
                        name = file.title ?: cleanName(fileName)
                        season = info.first
                        episode = info.second
                        posterUrl = "$mainUrl/services/img/$id"
                    }
                }
                .sortedWith(compareBy({ it.season ?: 0 }, { it.episode ?: 0 }, { it.name }))

            newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
                posterUrl = "$mainUrl/services/img/$id"
                plot = description?.let { Jsoup.parse(it).text() }
                this.year = year
                tags = meta.metadata?.subject.textList()
            }
        }
    }

    // ---------- playback ----------

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val id = data.substringBefore("|")
        val onlyFile = data.substringAfter("|", "").takeIf { it.isNotBlank() }

        val meta = try {
            fetchMeta(id)
        } catch (_: Exception) {
            return false
        }

        val files = meta.files.orEmpty()
        val subtitles = files.filter { it.isSubtitle() }

        val videos = files
            .filter { it.isVideo() && (onlyFile == null || it.name == onlyFile) }
            .sortedByDescending { it.size?.toLongOrNull() ?: 0L }

        if (videos.isEmpty()) return false

        for (video in videos) {
            val fileName = video.name ?: continue
            val videoBase = baseName(fileName)

            for (sub in subtitles) {
                val subName = sub.name ?: continue
                val subBase = baseName(subName)
                if (!(subBase.startsWith(videoBase) || videoBase.startsWith(subBase))) continue
                subtitleCallback(
                    newSubtitleFile(
                        subtitleLang(subName),
                        "$mainUrl/download/$id/${subName.encodeUtf8()}",
                    )
                )
            }

            callback(
                newExtractorLink(
                    source = this.name,
                    name = "Archive ${video.heightLabel()}",
                    url = "$mainUrl/download/$id/${fileName.encodeUtf8()}",
                ) {
                    quality = video.quality()
                    referer = "$mainUrl/"
                }
            )
        }

        return true
    }

    // ---------- archive helpers ----------

    private suspend fun fetchMeta(id: String): MetaResult {
        return tryParseJson<MetaResult>(app.get("$mainUrl/metadata/$id").text)
            ?: throw ErrorLoadingException("Metadata not found for $id")
    }

    private fun MetaResult.videoFiles(): List<ArchiveFile> {
        return files.orEmpty()
            .filter { it.isVideo() }
            .sortedByDescending { it.size?.toLongOrNull() ?: 0L }
            .distinctBy { baseName(it.name.orEmpty()) }
    }

    private fun ArchiveFile.isVideo(): Boolean {
        val fmt = format.orEmpty()
        val fileName = name.orEmpty().lowercase()
        return fmt.contains("MPEG4", true) ||
                fmt.contains("h.264", true) ||
                fmt.contains("Matroska", true) ||
                fmt.contains("Ogg Video", true) ||
                fmt.contains("WebM", true) ||
                fmt.contains("DivX", true) ||
                fileName.endsWith(".mp4") ||
                fileName.endsWith(".mkv") ||
                fileName.endsWith(".webm") ||
                fileName.endsWith(".ogv")
    }

    private fun ArchiveFile.isSubtitle(): Boolean {
        val fmt = format.orEmpty()
        val fileName = name.orEmpty().lowercase()
        return fmt.equals("SubRip", true) ||
                fmt.equals("WebVTT", true) ||
                fileName.endsWith(".srt") ||
                fileName.endsWith(".vtt")
    }

    private fun ArchiveFile.quality(): Int {
        val h = height.intValue()
        if (h != null && h > 0) {
            return when {
                h >= 2160 -> Qualities.P2160.value
                h >= 1440 -> Qualities.P1440.value
                h >= 1080 -> Qualities.P1080.value
                h >= 720 -> Qualities.P720.value
                h >= 480 -> Qualities.P480.value
                h >= 360 -> Qualities.P360.value
                else -> Qualities.P144.value
            }
        }

        val fileName = name.orEmpty().lowercase()
        return when {
            "2160p" in fileName || "4k" in fileName -> Qualities.P2160.value
            "1080p" in fileName -> Qualities.P1080.value
            "720p" in fileName -> Qualities.P720.value
            "480p" in fileName -> Qualities.P480.value
            "360p" in fileName -> Qualities.P360.value
            else -> Qualities.Unknown.value
        }
    }

    private fun ArchiveFile.heightLabel(): String {
        val h = height.intValue()
        return if (h != null && h > 0) "${h}p" else "MP4"
    }

    private fun baseName(fileName: String): String {
        return fileName.substringAfterLast('/')
            .substringBeforeLast('.')
            .replace(Regex("(?i)\\.ia$"), "")
            .replace(Regex("(?i)[-_ ]?512kb$"), "")
            .replace(Regex("(?i)[-_ ]?(480p|720p|1080p|1440p|2160p|4k)$"), "")
            .trim()
    }

    private fun cleanName(fileName: String): String {
        return baseName(fileName)
            .replace('_', ' ')
            .replace('.', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { fileName }
    }

    private fun episodeInfo(fileName: String): Pair<Int?, Int?> {
        val name = fileName.substringAfterLast('/').substringBeforeLast('.')

        Regex("(?i)S(\\d+)\\s*E(\\d+)").find(name)?.let {
            return it.groupValues[1].toIntOrNull() to it.groupValues[2].toIntOrNull()
        }
        Regex("(?i)Season\\s*(\\d+)\\D+Episode\\s*(\\d+)").find(name)?.let {
            return it.groupValues[1].toIntOrNull() to it.groupValues[2].toIntOrNull()
        }
        // "Show - 1.01" / "Show 2.05"
        Regex("(?:^|[\\s_-])(\\d{1,2})\\.(\\d{2})(?:\\D|$)").find(name)?.let {
            return it.groupValues[1].toIntOrNull() to it.groupValues[2].toIntOrNull()
        }
        // "301_Title" / "305 Title" (season digit + 2-digit episode)
        Regex("^(\\d)(\\d{2})[\\s_-]").find(name)?.let {
            return it.groupValues[1].toIntOrNull() to it.groupValues[2].toIntOrNull()
        }
        Regex("(?i)Episode\\s*(\\d+)").find(name)?.let {
            return null to it.groupValues[1].toIntOrNull()
        }
        Regex("(?i)E(\\d+)").find(name)?.let {
            return null to it.groupValues[1].toIntOrNull()
        }
        return null to null
    }

    private fun subtitleLang(fileName: String): String {
        val n = fileName.lowercase()
        return when {
            ".es." in n -> "Spanish"
            ".fr." in n -> "French"
            ".de." in n -> "German"
            ".hi." in n -> "Hindi"
            ".pt." in n -> "Portuguese"
            ".it." in n -> "Italian"
            ".ja." in n -> "Japanese"
            ".ru." in n -> "Russian"
            else -> "English"
        }
    }

    // ---------- JSON models ----------

    private data class SearchPage(
        val items: List<SearchResponse>,
        val hasNext: Boolean,
    )

    private data class SearchResult(
        val response: Docs?,
    )

    private data class Docs(
        val numFound: Int?,
        val docs: List<Doc>?,
    )

    private data class Doc(
        val identifier: String?,
        val title: JsonNode?,
        val year: JsonNode?,
    )

    private data class MetaResult(
        val metadata: Meta?,
        val files: List<ArchiveFile>?,
    )

    private data class Meta(
        val title: JsonNode?,
        val description: JsonNode?,
        val year: JsonNode?,
        val subject: JsonNode?,
    )

    private data class ArchiveFile(
        val name: String?,
        val format: String?,
        val height: JsonNode?,
        val title: String?,
        val size: String?,
    )

    companion object {
        private const val PAGE_SIZE = 24
    }
}

// ---------- JSON value helpers ----------

private fun JsonNode?.textValue(): String? {
    val node = this ?: return null
    if (node.isNull) return null
    return if (node.isArray) {
        node.joinToString(" ") { it.asText() }.ifBlank { null }
    } else {
        node.asText().ifBlank { null }
    }
}

private fun JsonNode?.textList(): List<String> {
    val node = this ?: return emptyList()
    if (node.isNull) return emptyList()
    return if (node.isArray) {
        node.mapNotNull { it.asText().ifBlank { null } }
    } else {
        node.asText().split(";").mapNotNull { it.trim().ifBlank { null } }
    }
}

private fun JsonNode?.intValue(): Int? {
    val node = this ?: return null
    if (node.isNull) return null
    return if (node.isArray) {
        node.get(0)?.takeIf { !it.isNull }?.asInt()
    } else {
        node.asInt()
    }
}

/**
 * Utf-8 URL encoding without the deprecated encodeUri():
 * spaces -> %20, path-safe characters preserved.
 */
private fun String.encodeUtf8(): String {
    return java.net.URLEncoder.encode(this, "UTF-8")
        .replace("+", "%20")
        .replace("%2F", "/")
        .replace("%3A", ":")
}
