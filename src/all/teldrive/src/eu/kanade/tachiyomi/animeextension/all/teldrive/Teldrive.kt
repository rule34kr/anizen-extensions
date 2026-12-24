package eu.kanade.tachiyomi.animeextension.all.teldrive

import android.content.SharedPreferences
import android.text.InputType
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.UnmeteredSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.source.AniSource
import keiyoushi.source.model.SAnimeUpdate
import keiyoushi.utils.LazyMutable
import keiyoushi.utils.formatBytes
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonString
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.ConcurrentHashMap

@Source
abstract class Teldrive :
    AniSource(),
    ConfigurableAnimeSource,
    UnmeteredSource {

    override var baseUrl by LazyMutable { apiBaseUrl.ifBlank { "https://teldrive.invalid" } }
    override val supportsLatest = false

    private val preferences by getPreferencesLazy()
    private val pageTokens = ConcurrentHashMap<String, String>()

    private val apiBaseUrl: String
        get() = preferences.apiBaseUrl.trim().trimEnd('/')

    private val apiKey: String
        get() = preferences.apiKey.trim()

    private val apiHeaders: Headers
        get() {
            require(apiBaseUrl.isNotBlank()) { "Enter your Teldrive API URL in extension settings." }
            require(apiKey.isNotBlank()) { "Enter your Teldrive API key in extension settings." }
            return Headers.Builder()
                .add("Accept", "application/json")
                .add("X-Api-Key", apiKey)
                .build()
        }

    private val streamHeaders: Headers
        get() {
            require(apiBaseUrl.isNotBlank()) { "Enter your Teldrive API URL in extension settings." }
            require(apiKey.isNotBlank()) { "Enter your Teldrive API key in extension settings." }
            return Headers.Builder()
                .add("Accept", "*/*")
                .add("X-Api-Key", apiKey)
                .build()
        }

    override suspend fun getPopularAnime(page: Int): AnimesPage =
        loadAnimePage(
            page = page,
            listingKey = "root:$apiBaseUrl:${preferences.rootFolderId}",
            scope = "folder",
            parentId = preferences.rootFolderId.ifBlank { null },
        )

    override suspend fun getSearchAnime(
        page: Int,
        query: String,
        filters: AnimeFilterList,
    ): AnimesPage {
        if (query.isBlank()) return getPopularAnime(page)

        return loadAnimePage(
            page = page,
            listingKey = "search:$apiBaseUrl:${preferences.rootFolderId}:$query",
            scope = "recursive",
            parentId = preferences.rootFolderId.ifBlank { null },
            search = query,
        )
    }

    private suspend fun loadAnimePage(
        page: Int,
        listingKey: String,
        scope: String,
        parentId: String?,
        search: String? = null,
    ): AnimesPage {
        val cursor = if (page == 1) {
            pageTokens.remove(listingKey)
            null
        } else {
            pageTokens[listingKey] ?: return AnimesPage(emptyList(), false)
        }

        val response = requestFiles(scope, parentId, search, cursor)
        response.nextCursor?.let { pageTokens[listingKey] = it } ?: pageTokens.remove(listingKey)

        val animeList = response.items
            .filter { it.status == "active" }
            .filter { it.kind == "folder" || it.isVideo() }
            .map { file ->
                SAnime.create().apply {
                    title = file.name
                    url = file.toLink().toJsonString()
                    thumbnail_url = null
                }
            }

        return AnimesPage(animeList, response.nextCursor != null)
    }

    override fun getAnimeUrl(anime: SAnime): String {
        val link = anime.url.parseAs<TeldriveLink>()
        return "$apiBaseUrl/v1/files/${link.id}"
    }

    override suspend fun fetchAnimeUpdate(
        anime: SAnime,
        episodes: List<SEpisode>,
        fetchDetails: Boolean,
        fetchEpisodes: Boolean,
    ): SAnimeUpdate {
        if (!fetchEpisodes) return SAnimeUpdate(anime, episodes)

        val link = anime.url.parseAs<TeldriveLink>()
        val files = if (link.kind == "file") {
            listOf(
                TeldriveFile(
                    id = link.id,
                    name = link.name,
                    kind = "file",
                    size = link.size,
                    encryption = link.encrypted,
                    parentPath = link.parentPath,
                ),
            )
        } else {
            listAllFiles(parentId = link.id)
        }

        val videoFiles = files
            .filter { it.kind == "file" && it.isVideo() }
            .sortedWith(
                compareBy<TeldriveFile> { it.episodeNumber() ?: Float.MAX_VALUE }
                    .thenBy { it.name.lowercase() },
            )

        val episodeList = videoFiles.mapIndexed { index, file ->
            SEpisode.create().apply {
                name = file.name
                url = file.toLink().toJsonString()
                episode_number = file.episodeNumber() ?: (index + 1).toFloat()
                scanlator = buildString {
                    file.parentPath?.takeIf { it.isNotBlank() }?.let { append("/$it") }
                    file.size?.takeIf { it > 0 }?.let {
                        if (isNotEmpty()) append(" • ")
                        append(it.formatBytes())
                    }
                }.takeIf { it.isNotBlank() }
            }
        }

        return SAnimeUpdate(anime, episodeList)
    }

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> =
        listOf(Hoster(hosterName = "Teldrive", internalData = episode.url))

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        val link = hoster.internalData.parseAs<TeldriveLink>()
        return listOf(
            Video(
                videoUrl = contentUrl(link),
                videoTitle = link.name,
                headers = streamHeaders,
            ),
        )
    }

    private fun contentUrl(link: TeldriveLink): String =
        apiBaseUrl.toHttpUrl().newBuilder()
            .addPathSegment("v1")
            .addPathSegment("files")
            .addPathSegment(link.id)
            .addPathSegment("content")
            .addPathSegment(link.name)
            .build()
            .toString()

    private suspend fun listAllFiles(parentId: String): List<TeldriveFile> {
        val result = mutableListOf<TeldriveFile>()
        var cursor: String? = null
        do {
            val response = requestFiles("recursive", parentId, cursor = cursor)
            result += response.items
            cursor = response.nextCursor
        } while (cursor != null)
        return result
    }

    private suspend fun requestFiles(
        scope: String,
        parentId: String?,
        search: String? = null,
        cursor: String? = null,
    ): TeldriveFilesResponse {
        val url = apiBaseUrl.toHttpUrl().newBuilder()
            .addPathSegment("v1")
            .addPathSegment("files")
            .addQueryParameter("scope", scope)
            .addQueryParameter("status", "active")
            .addQueryParameter("sort", "name")
            .addQueryParameter("order", "asc")
            .addQueryParameter("limit", "2000")
            .apply {
                parentId?.let { addQueryParameter("parentId", it) }
                search?.let { addQueryParameter("search", it) }
                cursor?.let { addQueryParameter("cursor", it) }
            }
            .build()

        val response = client.get(url, apiHeaders, ensureSuccess = false)
        if (!response.isSuccessful) {
            val message = runCatching { response.body.string() }.getOrDefault("")
            val code = response.code
            response.close()
            throw Exception("Teldrive API error ($code): ${message.ifBlank { "Request failed" }}")
        }
        return response.parseAs<TeldriveFilesResponse>()
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        EditTextPreference(screen.context).apply {
            key = API_URL_PREF
            title = "Teldrive API URL"
            summary = "API base URL, including /api. Example: https://your-server.example/api"
            dialogTitle = "Teldrive API URL"
            setDefaultValue(DEFAULT_API_URL)
        }.also(screen::addPreference)

        EditTextPreference(screen.context).apply {
            key = API_KEY_PREF
            title = "API key"
            summary = "Teldrive X-Api-Key value"
            dialogTitle = "API key"
            setDefaultValue("")
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
        }.also(screen::addPreference)

        EditTextPreference(screen.context).apply {
            key = ROOT_FOLDER_PREF
            title = "Root folder ID (optional)"
            summary = "List this folder instead of the drive root. Leave blank to use the drive root."
            dialogTitle = "Root folder ID"
            setDefaultValue("")
        }.also(screen::addPreference)
    }

    private fun TeldriveFile.isVideo(): Boolean {
        val extension = name.substringAfterLast('.', "").lowercase()
        return mimeType?.startsWith("video/", ignoreCase = true) == true ||
            extension in VIDEO_EXTENSIONS
    }

    private fun TeldriveFile.episodeNumber(): Float? =
        EPISODE_NUMBER_REGEX.find(name)?.groupValues?.getOrNull(1)?.toFloatOrNull()

    private val SharedPreferences.apiBaseUrl: String
        get() = getString(API_URL_PREF, DEFAULT_API_URL) ?: DEFAULT_API_URL

    private val SharedPreferences.apiKey: String
        get() = getString(API_KEY_PREF, "") ?: ""

    private val SharedPreferences.rootFolderId: String
        get() = getString(ROOT_FOLDER_PREF, "") ?: ""

    companion object {
        private const val API_URL_PREF = "teldrive_api_url"
        private const val API_KEY_PREF = "teldrive_api_key"
        private const val ROOT_FOLDER_PREF = "teldrive_root_folder_id"
        private const val DEFAULT_API_URL = ""

        private val VIDEO_EXTENSIONS = setOf(
            "mkv", "mp4", "m4v", "webm", "avi", "mov", "wmv", "flv", "ts", "m2ts", "mpg", "mpeg", "ogv",
        )

        private val EPISODE_NUMBER_REGEX =
            Regex("""(?i)(?:S\d{1,2}E|EP?\.?\s*)(\d+(?:\.\d+)?)""")
    }
}
