package eu.kanade.tachiyomi.animeextension.all.teldrive

import android.content.SharedPreferences
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.UnmeteredSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import keiyoushi.source.AniSource
import keiyoushi.source.model.Related
import keiyoushi.source.model.SAnimeSeasonUpdate
import keiyoushi.source.model.SAnimeUpdate
import keiyoushi.utils.LazyMutable
import keiyoushi.utils.formatBytes
import keiyoushi.utils.get
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonString
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.ConcurrentHashMap

class Teldrive(internal val suffix: String) :
    AniSource(),
    ConfigurableAnimeSource,
    UnmeteredSource {

    internal val preferences by getPreferencesLazy()
    private val pageTokens = ConcurrentHashMap<String, String>()
    internal val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    internal val apiBaseUrl: String
        get() = preferences.apiBaseUrl.trim().trimEnd('/')

    internal val apiKey: String
        get() = preferences.apiKey.trim()

    private val displayName: String
        get() = preferences.displayName.ifBlank { suffix }

    private val isStreamerStructure: Boolean
        get() = preferences.folderStructure == FOLDER_STRUCTURE_STREAMER

    override var baseUrl by LazyMutable { apiBaseUrl.ifBlank { "https://teldrive.invalid" } }
    override val lang = "all"
    override val name: String
        get() = "Teldrive ($displayName)"
    override val supportsLatest = false
    override val versionId = 1

    override val id: Long by lazy {
        val key = "teldrive ($suffix)/all/$versionId"
        val bytes = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        val value = bytes.take(8).fold(0L) { hash, byte ->
            (hash shl 8) or (byte.toLong() and 0xffL)
        }
        value and Long.MAX_VALUE
    }

    private val apiHeaders: Headers
        get() {
            checkConfiguration()
            return Headers.Builder().add("Accept", "application/json").add("X-Api-Key", apiKey).build()
        }

    private val streamHeaders: Headers
        get() {
            checkConfiguration()
            return Headers.Builder().add("Accept", "*/*").add("X-Api-Key", apiKey).build()
        }

    override fun headersBuilder(): Headers.Builder = super.headersBuilder().apply {
        if (apiKey.isNotBlank()) set("X-Api-Key", apiKey)
    }

    internal fun checkConfiguration() {
        require(apiBaseUrl.isNotBlank()) { "확장앱 설정에서 Teldrive API 주소를 입력하세요." }
        require(apiKey.isNotBlank()) { "확장앱 설정에서 API 키를 입력하세요." }
    }

    override suspend fun getPopularAnime(page: Int): AnimesPage {
        val rootId = resolveRootFolderId()
        return loadAnimePage(page, "root:$apiBaseUrl:$rootId", "folder", rootId)
    }

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        if (query.isBlank()) return getPopularAnime(page)
        val rootId = resolveRootFolderId()
        return loadAnimePage(page, "search:$apiBaseUrl:$rootId:$query", "recursive", rootId, query)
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
            .filter { it.kind == "folder" || episodeParser.run { it.isVideo() } }
            .map { file ->
                SAnime.create().apply {
                    title = file.name
                    val folderRole = if (
                        isStreamerStructure && scope == "folder" && file.kind == "folder"
                    ) {
                        FOLDER_ROLE_STREAMER
                    } else {
                        FOLDER_ROLE_ANIME
                    }
                    url = file.toLink().withFolderRole(folderRole).toJsonString()
                    if (file.kind == "folder") {
                        val folderFiles = listFolderFiles(file.id)
                        metadataReader.applyFolderCover(this, folderFiles, file.id)
                    }
                }
            }
        return AnimesPage(animeList, response.nextCursor != null)
    }

    private suspend fun resolveRootFolderId(): String? {
        preferences.getString(ROOT_FOLDER_ID_PREF, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val legacyName = preferences.rootFolderName.trim()
        if (legacyName.isBlank()) return null
        val folders = listFolderFiles(null)
        val resolved = folders.firstOrNull {
            it.kind == "folder" && it.name.equals(legacyName, ignoreCase = true)
        } ?: throw Exception("드라이브 최상위에서 루트 폴더 '$legacyName'을(를) 찾을 수 없습니다.")
        preferences.edit().putString(ROOT_FOLDER_ID_PREF, resolved.id).apply()
        return resolved.id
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
        if (!fetchDetails && !fetchEpisodes) return SAnimeUpdate(anime, episodes)

        val link = anime.url.parseAs<TeldriveLink>()
        val files = when {
            link.kind == "file" -> listOf(
                TeldriveFile(
                    id = link.id,
                    name = link.name,
                    kind = "file",
                    size = link.size,
                    encryption = link.encrypted,
                    parentId = link.parentId,
                    parentPath = link.parentPath,
                ),
            )
            link.folderRole == FOLDER_ROLE_STREAMER -> listFolderFiles(link.id)
            fetchEpisodes -> listAllFiles(link.id)
            else -> listFolderFiles(link.id)
        }
        val updatedAnime = if (fetchDetails && link.kind == "folder") {
            metadataReader.applyNfoMetadata(anime, files, link.id)
        } else {
            anime
        }
        if (link.folderRole == FOLDER_ROLE_STREAMER || !fetchEpisodes) {
            return SAnimeUpdate(updatedAnime, if (link.folderRole == FOLDER_ROLE_STREAMER) emptyList() else episodes)
        }

        val videoFiles = files.filter { it.kind == "file" && episodeParser.run { it.isVideo() } }
            .sortedWith(
                compareBy<TeldriveFile> { episodeParser.run { it.seasonGroupOrder() }.first }
                    .thenBy { episodeParser.run { it.seasonGroupOrder() }.second }
                    .thenBy { it.parentPath.orEmpty().lowercase() }
                    .thenBy { episodeParser.run { it.episodeNumber() } ?: Float.MAX_VALUE }
                    .thenBy { it.name.lowercase() },
            )

        val nfoFilesByName = files.asSequence()
            .filter { it.kind == "file" && it.name.endsWith(".nfo", true) }
            .groupBy { it.name.lowercase() }

        val episodeList = videoFiles.mapIndexed { index, file ->
            val episodeNfo = metadataReader.readEpisodeMetadata(metadataReader.findEpisodeNfo(nfoFilesByName, file))
            val episodeNumber = episodeParser.run { file.episodeNumber() } ?: (index + 1).toFloat()
            SEpisode.create().apply {
                val folderMarker = episodeParser.run { file.seasonFolderMarker() }
                val fileHasSpecialMarker = episodeParser.isSpecial(file.name)
                name = buildString {
                    val seasonNumber = episodeParser.seasonNumber(file.name)
                        ?: folderMarker?.removePrefix("Season ")?.toIntOrNull()
                    val isSpecial = fileHasSpecialMarker || folderMarker == "Season 0"
                    val marker = when {
                        isSpecial -> "S0"
                        seasonNumber != null && seasonNumber > 0 -> "S$seasonNumber"
                        else -> null
                    }
                    marker?.let {
                        append(it)
                        append("E")
                        append(episodeParser.run { episodeNumber.toEpisodeLabel() })
                        append(" - ")
                    }
                    append(
                        episodeNfo?.title
                            ?.takeIf { it.isNotBlank() }
                            ?: file.name
                    )
                }
                url = file.toLink().toJsonString()
                episode_number = episodeNumber
                scanlator = buildString {
                    file.parentPath?.takeIf { it.isNotBlank() }?.let { append(it) }
                    file.size?.takeIf { it > 0 }?.let {
                        if (isNotEmpty()) append(" • ")
                        append(it.formatBytes())
                    }
                }.takeIf { it.isNotBlank() }
                summary = episodeNfo?.plot
            }
        }
        return SAnimeUpdate(updatedAnime, episodeList)
    }

    override val hasRelatedAnime: Boolean
        get() = isStreamerStructure

    override suspend fun fetchRelatedAnime(anime: SAnime): List<Related> {
        if (!isStreamerStructure) return emptyList()

        val link = anime.url.parseAs<TeldriveLink>()
        if (link.kind != "folder" || link.folderRole != FOLDER_ROLE_STREAMER) return emptyList()

        val animeFolders = loadAnimeFolders(link.id)
        return if (animeFolders.isEmpty()) emptyList() else listOf(Related("작품", animeFolders))
    }

    override suspend fun fetchAnimeSeasonUpdate(
        anime: SAnime,
        seasons: List<SAnime>,
        fetchDetails: Boolean,
        fetchSeasons: Boolean,
    ): SAnimeSeasonUpdate {
        val link = anime.url.parseAs<TeldriveLink>()
        if (!isStreamerStructure || link.folderRole != FOLDER_ROLE_STREAMER || link.kind != "folder") {
            return SAnimeSeasonUpdate(anime, seasons)
        }

        val files = if (fetchDetails || fetchSeasons) listFolderFiles(link.id) else emptyList()
        val updatedAnime = if (fetchDetails) metadataReader.applyNfoMetadata(anime, files, link.id) else anime
        if (!fetchSeasons) return SAnimeSeasonUpdate(updatedAnime, seasons)

        val seasonList = loadAnimeFolders(link.id, files)
        return SAnimeSeasonUpdate(updatedAnime, seasonList)
    }

    private suspend fun loadAnimeFolders(
        parentId: String,
        parentFiles: List<TeldriveFile>? = null,
    ): List<SAnime> {
        val folders = parentFiles ?: listFolderFiles(parentId)
        return folders.asSequence()
            .filter { it.kind == "folder" && it.status == "active" }
            .toList()
            .map { folder ->
                val anime = SAnime.create().apply {
                    title = folder.name
                    url = folder.toLink().withFolderRole(FOLDER_ROLE_ANIME).toJsonString()
                }
                val folderFiles = listFolderFiles(folder.id)
                metadataReader.applyNfoMetadata(anime, folderFiles, folder.id)
            }
    }

    private fun TeldriveLink.toFileMetadata() = TeldriveFile(
        id = id,
        name = name,
        kind = kind,
        size = size,
        encryption = encrypted,
        parentId = parentId,
        parentPath = parentPath,
    )

    private suspend fun readNfo(file: TeldriveFile): Document? = try {
        client.get(contentUrl(file.toLink()).toHttpUrl(), streamHeaders).use { response ->
            if (response.isSuccessful) {
                Jsoup.parse(response.body.string(), "", Parser.xmlParser())
            } else {
                null
            }
        }
    } catch (error: kotlinx.coroutines.CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> =
        listOf(Hoster(hosterName = "Teldrive", internalData = episode.url))

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        val link = hoster.internalData.parseAs<TeldriveLink>()
        val siblingFiles = listFolderFiles(link.parentId)
        val subtitleFiles = siblingFiles
            .filter { it.kind == "file" && episodeParser.run { it.isSubtitle() } }
            .filter { episodeParser.run { it.matchesEpisode(link.name) } }
        val subtitleTracks = subtitleFiles.map { Track(contentUrl(it.toLink()), episodeParser.run { it.subtitleLanguage() }) }
        val siblingNfoFiles = siblingFiles.asSequence()
            .filter { it.kind == "file" && it.name.endsWith(".nfo", true) }
            .groupBy { it.name.lowercase() }
        val episodeNfo = metadataReader.readEpisodeMetadata(metadataReader.findEpisodeNfo(siblingNfoFiles, link.toFileMetadata()))?.title
        return listOf(
            Video(
                videoUrl = contentUrl(link),
                videoTitle = episodeNfo ?: link.name,
                headers = streamHeaders,
                subtitleTracks = subtitleTracks,
            ),
        )
    }

    private fun contentUrl(link: TeldriveLink): String {
        checkConfiguration()
        return apiBaseUrl.toHttpUrl().newBuilder()
            .addPathSegment("v1")
            .addPathSegment("files")
            .addPathSegment(link.id)
            .addPathSegment("content")
            .addPathSegment(link.name)
            .build()
            .toString()
    }

    private val metadataReader by lazy { TeldriveMetadataReader(::readNfo, ::contentUrl) }

    private val api by lazy {
        TeldriveApi(
            baseUrl = { apiBaseUrl },
            headers = { apiHeaders },
            checkConfiguration = ::checkConfiguration,
            request = { url, headers -> client.get(url, headers) },
        )
    }

    private suspend fun listAllFiles(parentId: String): List<TeldriveFile> = api.listAllFiles(parentId)
    internal suspend fun listFolderFiles(parentId: String?): List<TeldriveFile> = api.listFolderFiles(parentId)
    private suspend fun requestFiles(
        scope: String,
        parentId: String?,
        search: String? = null,
        cursor: String? = null,
    ): TeldriveFilesResponse = api.requestFiles(scope, parentId, search, cursor)

    override fun setupPreferenceScreen(screen: PreferenceScreen) = TeldriveSettings(this).setupPreferenceScreen(screen)

    private val episodeParser by lazy { TeldriveEpisodeParser() }

    private val SharedPreferences.apiBaseUrl: String
        get() = getString(API_URL_PREF, "") ?: ""

    private val SharedPreferences.apiKey: String
        get() = getString(API_KEY_PREF, "") ?: ""

    private val SharedPreferences.rootFolderName: String
        get() = getString(ROOT_FOLDER_PREF, "") ?: ""

    private val SharedPreferences.displayName: String
        get() = getString(DISPLAY_NAME_PREF, suffix) ?: suffix

    private val SharedPreferences.folderStructure: String
        get() = getString(FOLDER_STRUCTURE_PREF, FOLDER_STRUCTURE_FLAT) ?: FOLDER_STRUCTURE_FLAT

    companion object {
        internal const val EXTRA_SOURCES_COUNT_KEY = "teldrive_extra_sources_count"
        internal const val EXTRA_SOURCES_COUNT_DEFAULT = "3"
        internal const val DISPLAY_NAME_PREF = "teldrive_display_name"
        internal const val API_URL_PREF = "teldrive_api_url"
        internal const val API_KEY_PREF = "teldrive_api_key"
        internal const val ROOT_FOLDER_PREF = "teldrive_root_folder_name"
        internal const val ROOT_FOLDER_ID_PREF = "teldrive_root_folder_id"
        internal const val ROOT_FOLDER_PICKER_PREF = "teldrive_root_folder_picker"
        internal const val FOLDER_STRUCTURE_PREF = "teldrive_folder_structure"
        internal const val FOLDER_STRUCTURE_FLAT = "flat"
        internal const val FOLDER_STRUCTURE_STREAMER = "streamer"
        internal const val FOLDER_ROLE_STREAMER = "streamer"
        internal const val FOLDER_ROLE_ANIME = "anime"
        internal val COVER_FILE_NAMES = listOf(
            "poster.jpg", "poster.jpeg", "poster.png", "poster.webp",
            "folder.jpg", "folder.jpeg", "folder.png", "folder.webp",
            "cover.jpg", "cover.jpeg", "cover.png", "cover.webp",
            "default.jpg", "default.jpeg", "default.png", "default.webp",
        )
    }
}
