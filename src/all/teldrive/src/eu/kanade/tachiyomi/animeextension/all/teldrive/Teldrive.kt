package eu.kanade.tachiyomi.animeextension.all.teldrive

import android.app.AlertDialog
import android.content.SharedPreferences
import android.widget.Toast
import android.text.InputType
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import eu.kanade.tachiyomi.animesource.AnimeSource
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
import keiyoushi.utils.addListPreference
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class Teldrive(private val suffix: String) :
    AniSource(),
    ConfigurableAnimeSource,
    UnmeteredSource {

    internal val preferences by getPreferencesLazy()
    private val pageTokens = ConcurrentHashMap<String, String>()
    private val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val apiBaseUrl: String
        get() = preferences.apiBaseUrl.trim().trimEnd('/')

    private val apiKey: String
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
        (0..7).map { bytes[it].toLong() and 0xff shl 8 * (7 - it) }.reduce(Long::or) and Long.MAX_VALUE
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

    private fun checkConfiguration() {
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
            .filter { it.kind == "folder" || it.isVideo() }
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
                        applyFolderCover(this, folderFiles, file.id)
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
        return folders.firstOrNull {
            it.kind == "folder" && it.name.equals(legacyName, ignoreCase = true)
        }?.id ?: throw Exception("드라이브 최상위에서 루트 폴더 '$legacyName'을(를) 찾을 수 없습니다.")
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
        val files = if (link.kind == "file") {
            listOf(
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
        } else if (link.folderRole == FOLDER_ROLE_STREAMER) {
            listFolderFiles(link.id)
        } else {
            listAllFiles(link.id)
        }
        val updatedAnime = if (fetchDetails && link.kind == "folder") {
            applyNfoMetadata(anime, files, link.id)
        } else {
            anime
        }
        if (link.folderRole == FOLDER_ROLE_STREAMER || !fetchEpisodes) {
            return SAnimeUpdate(updatedAnime, if (link.folderRole == FOLDER_ROLE_STREAMER) emptyList() else episodes)
        }

        val videoFiles = files.filter { it.kind == "file" && it.isVideo() }
            .sortedWith(
                compareBy<TeldriveFile> { it.seasonGroupOrder().first }
                    .thenBy { it.seasonGroupOrder().second }
                    .thenBy { it.parentPath.orEmpty().lowercase() }
                    .thenBy { it.episodeNumber() ?: Float.MAX_VALUE }
                    .thenBy { it.name.lowercase() },
            )

        val nfoFilesByName = files.asSequence()
            .filter { it.kind == "file" && it.name.endsWith(".nfo", true) }
            .groupBy { it.name.lowercase() }

        val episodeList = videoFiles.mapIndexed { index, file ->
            val episodeNfo = findEpisodeNfo(nfoFilesByName, file)?.let { readNfo(it) }
            val episodeNumber = file.episodeNumber() ?: (index + 1).toFloat()
            SEpisode.create().apply {
                val folderMarker = file.seasonFolderMarker()
                val fileHasSpecialMarker = SPECIAL_FOLDER_REGEX.containsMatchIn(file.name)
                name = buildString {
                    val seasonNumber = SEASON_GROUP_REGEX.find(file.name)?.groupValues?.getOrNull(1)?.toIntOrNull()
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
                        append(episodeNumber.toEpisodeLabel())
                        append(" - ")
                    }
                    append(
                        episodeNfo?.textOf("title")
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
                summary = episodeNfo?.textOf("plot")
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
        val updatedAnime = if (fetchDetails) applyNfoMetadata(anime, files, link.id) else anime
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
            .map { folder ->
                folder to SAnime.create().apply {
                    title = folder.name
                    url = folder.toLink().withFolderRole(FOLDER_ROLE_ANIME).toJsonString()
                }
            }
            .toList()
            .map { (folder, anime) ->
                applyNfoMetadata(anime, listFolderFiles(folder.id), folder.id)
            }
    }

    private fun applyFolderCover(anime: SAnime, files: List<TeldriveFile>, folderId: String) {
        val coverFile = COVER_FILE_NAMES.firstNotNullOfOrNull { preferred ->
            files.firstOrNull {
                it.kind == "file" && it.name.equals(preferred, true) &&
                    (it.parentId == folderId || it.parentId == null)
            }
        }
        coverFile?.let { anime.thumbnail_url = contentUrl(it.toLink()) }
    }

    private suspend fun applyNfoMetadata(anime: SAnime, files: List<TeldriveFile>, folderId: String): SAnime {
        applyFolderCover(anime, files, folderId)

        val preferredNames = listOf("tvshow.nfo", "movie.nfo", "season.nfo")
        val nfoFile = preferredNames.firstNotNullOfOrNull { preferred ->
            files.firstOrNull { it.name.equals(preferred, true) && (it.parentId == folderId || it.parentId == null) }
        } ?: files.firstOrNull {
            it.name.endsWith(".nfo", true) && (it.parentId == folderId || it.parentId == null)
        } ?: return anime
        val document = readNfo(nfoFile) ?: return anime
        document.textOf("title")?.let { anime.title = it }
        document.textOf("plot")?.let { anime.description = it }
        document.select("genre").map { it.text().trim() }.filter { it.isNotBlank() }
            .takeIf { it.isNotEmpty() }?.let { anime.genre = it.distinct().joinToString() }
        document.select("studio").map { it.text().trim() }.filter { it.isNotBlank() }
            .takeIf { it.isNotEmpty() }?.let { anime.author = it.distinct().joinToString() }
        document.textOf("status")?.let {
            anime.status = when (it.lowercase()) {
                "ended", "completed" -> SAnime.COMPLETED
                "continuing", "ongoing" -> SAnime.ONGOING
                else -> anime.status
            }
        }
        return anime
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

    private fun findEpisodeNfo(
        filesByName: Map<String, List<TeldriveFile>>,
        video: TeldriveFile,
    ): TeldriveFile? {
        val expectedName = "${video.nameWithoutExtension()}.nfo"
        return filesByName[expectedName.lowercase()]?.firstOrNull {
            it.parentId == video.parentId || it.parentId == null || video.parentId == null
        }
    }

    private suspend fun readNfo(file: TeldriveFile): Document? = runCatching {
        client.get(contentUrl(file.toLink()).toHttpUrl(), streamHeaders).use { response ->
            Jsoup.parse(response.body.string(), "", Parser.xmlParser())
        }
    }.getOrNull()

    private fun Document.textOf(tag: String): String? = selectFirst(tag)?.text()?.trim()?.takeIf { it.isNotBlank() }

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> = listOf(Hoster(hosterName = "Teldrive", internalData = episode.url))

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        val link = hoster.internalData.parseAs<TeldriveLink>()
        val siblingFiles = listFolderFiles(link.parentId)
        val subtitleFiles = siblingFiles
            .filter { it.kind == "file" && it.isSubtitle() }
            .filter { it.matchesEpisode(link.name) }
        val subtitleTracks = subtitleFiles.map { Track(contentUrl(it.toLink()), it.subtitleLanguage()) }
        val siblingNfoFiles = siblingFiles.asSequence()
            .filter { it.kind == "file" && it.name.endsWith(".nfo", true) }
            .groupBy { it.name.lowercase() }
        val episodeNfo = findEpisodeNfo(siblingNfoFiles, link.toFileMetadata())?.let { readNfo(it)?.textOf("title") }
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

    private suspend fun listFolderFiles(parentId: String?): List<TeldriveFile> {
        val result = mutableListOf<TeldriveFile>()
        var cursor: String? = null
        do {
            val response = requestFiles("folder", parentId, cursor = cursor)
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
        checkConfiguration()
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
        val response = client.get(url, apiHeaders)
        if (!response.isSuccessful) {
            val message = runCatching { response.body.string() }.getOrDefault("")
            val code = response.code
            response.close()
            throw Exception("Teldrive API 오류 ($code): ${message.ifBlank { "요청에 실패했습니다." }}")
        }
        return response.parseAs<TeldriveFilesResponse>()
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        if (suffix == "1") {
            screen.addListPreference(
                key = EXTRA_SOURCES_COUNT_KEY,
                default = EXTRA_SOURCES_COUNT_DEFAULT,
                title = "인스턴스 수",
                summary = "생성할 Teldrive 인스턴스 수입니다. 1~10개까지 설정할 수 있으며 변경 후 확장앱을 다시 시작해야 적용됩니다.",
                entries = (1..10).map { it.toString() },
                entryValues = (1..10).map { it.toString() },
                restartRequired = true,
            )
        }
        EditTextPreference(screen.context).apply {
            key = DISPLAY_NAME_PREF
            title = "인스턴스 이름"
            summary = "소스 목록에 표시할 이름입니다. 비워 두면 기본 인스턴스 번호를 사용합니다."
            dialogTitle = "인스턴스 이름"
            setDefaultValue(suffix)
        }.also(screen::addPreference)
        EditTextPreference(screen.context).apply {
            key = API_URL_PREF
            title = "Teldrive API 주소"
            summary = "Teldrive API 기본 주소입니다. /api 경로까지 입력하세요. 예: https://example.com/api"
            dialogTitle = "Teldrive API 주소"
            setDefaultValue("")
            setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        }.also(screen::addPreference)
        EditTextPreference(screen.context).apply {
            key = API_KEY_PREF
            title = "API 키"
            summary = "Teldrive에서 발급한 API 키입니다. 요청 시 X-Api-Key 인증 헤더로 전송됩니다."
            dialogTitle = "API 키"
            setDefaultValue("")
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
        }.also(screen::addPreference)
        Preference(screen.context).apply {
            key = ROOT_FOLDER_PICKER_PREF
            title = "루트 폴더"
            summary = preferences.rootFolderName.ifBlank { "전체 폴더" }
            setOnPreferenceClickListener {
                showFolderPicker(screen.context, emptyList(), this)
                true
            }
        }.also(screen::addPreference)
        screen.addListPreference(
            key = FOLDER_STRUCTURE_PREF,
            default = FOLDER_STRUCTURE_FLAT,
            title = "폴더 구조",
            summary = "이 인스턴스에서 Teldrive 폴더를 표시하는 방식을 선택합니다. 탐색기 구조에서는 스트리머 항목의 Recommendations에서 작품 폴더를 선택합니다.",
            entries = listOf("Jellyfin 구조", "탐색기 구조"),
            entryValues = listOf(FOLDER_STRUCTURE_FLAT, FOLDER_STRUCTURE_STREAMER),
        )
    }

    private fun showFolderPicker(
        context: android.content.Context,
        folderStack: List<TeldriveFile>,
        rootPreference: Preference,
    ) {
        if (apiBaseUrl.isBlank() || apiKey.isBlank()) {
            Toast.makeText(context, "먼저 Teldrive API 주소와 API 키를 입력하세요.", Toast.LENGTH_LONG).show()
            return
        }
        settingsScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    listFolderFiles(folderStack.lastOrNull()?.id)
                        .filter { it.kind == "folder" && it.status == "active" }
                }
            }
            result.onSuccess { folders ->
                val labels = buildList {
                    if (folderStack.isNotEmpty()) add(".. (상위 폴더)")
                    addAll(folders.map { "폴더 · " + it.name })
                }.toTypedArray()
                val currentPath = folderStack.joinToString("/") { it.name }
                AlertDialog.Builder(context)
                    .setTitle("루트 폴더 선택 · " + currentPath.ifBlank { "드라이브 최상위" })
                    .setItems(labels) { _, which ->
                        val parentOffset = if (folderStack.isEmpty()) 0 else 1
                        if (parentOffset == 1 && which == 0) {
                            showFolderPicker(context, folderStack.dropLast(1), rootPreference)
                        } else {
                            val folder = folders[which - parentOffset]
                            showFolderPicker(context, folderStack + folder, rootPreference)
                        }
                    }
                    .setPositiveButton("현재 폴더 선택") { _, _ ->
                        val selected = folderStack.lastOrNull()
                        preferences.edit().apply {
                            if (selected == null) remove(ROOT_FOLDER_ID_PREF)
                            else putString(ROOT_FOLDER_ID_PREF, selected.id)
                            putString(ROOT_FOLDER_PREF, selected?.name.orEmpty())
                        }.apply()
                        rootPreference.summary = selected?.name ?: "전체 폴더"
                        Toast.makeText(context, "루트 폴더를 저장했습니다.", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("취소", null)
                    .show()
            }.onFailure {
                Toast.makeText(context, "폴더 목록을 불러오지 못했습니다: " + it.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun TeldriveFile.isVideo(): Boolean {
        val extension = name.substringAfterLast('.', "").lowercase()
        return mimeType?.startsWith("video/", ignoreCase = true) == true || extension in VIDEO_EXTENSIONS
    }

    private fun TeldriveFile.isSubtitle(): Boolean = name.substringAfterLast('.', "").lowercase() in SUBTITLE_EXTENSIONS

    private fun TeldriveFile.episodeNumber(): Float? = episodeNumberFrom(name)?.second

    private fun TeldriveFile.seasonFolderMarker(): String? {
        val path = parentPath.orEmpty().replace('\\', '/')
        val segments = path.split('/').filter { it.isNotBlank() }
        val seasonSegment = segments.lastOrNull { SEASON_GROUP_REGEX.containsMatchIn(it) }
        if (seasonSegment != null) {
            val number = SEASON_GROUP_REGEX.find(seasonSegment)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (number != null) return "Season $number"
        }
        val specialSegment = segments.lastOrNull { SPECIAL_FOLDER_REGEX.containsMatchIn(it) }
        return if (specialSegment != null) "Season 0" else null
    }

    private fun TeldriveFile.seasonGroupOrder(): Pair<Int, Int> {
        val ownSeason = SEASON_GROUP_REGEX.find(name)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val pathSeason = seasonFolderMarker()?.removePrefix("Season ")?.toIntOrNull()
        val season = ownSeason ?: pathSeason
        if (season != null && season > 0) return 0 to season
        if (season == 0 || SPECIAL_FOLDER_REGEX.containsMatchIn(name) || seasonFolderMarker() == "Season 0") return 1 to 0
        return 2 to 0
    }

    private fun TeldriveFile.matchesEpisode(videoName: String): Boolean {
        if (videoName.normalizedSubtitleStem() == nameWithoutExtension().normalizedSubtitleStem()) {
            return true
        }
        val videoEpisode = episodeNumberFrom(videoName) ?: return false
        val subtitleEpisode = episodeNumberFrom(name) ?: return false
        if (videoEpisode.second != subtitleEpisode.second) return false
        return videoEpisode.first == null || subtitleEpisode.first == null || videoEpisode.first == subtitleEpisode.first
    }

    private fun String.normalizedSubtitleStem(): String {
        var result = substringBeforeLast('.', this).trim()
        result = result.replace(
            Regex("""(?i)(?:[._ -]|\[|\()(?:ko|kor|korean|en|eng|english|ja|jpn|japanese|zh|chi|zho|chinese)(?:\]|\))?$"""),
            "",
        ).trim()
        while (true) {
            val cleaned = result.replace(TRAILING_METADATA_REGEX, "").trimEnd()
            if (cleaned == result) break
            result = cleaned
        }
        return result.lowercase().filter { it.isLetterOrDigit() }
    }

    private fun episodeNumberFrom(fileName: String): Pair<Int?, Float>? {
        val stem = fileName.substringBeforeLast('.', fileName).trim()
        val seasonEpisode = SEASON_EPISODE_REGEX.find(stem)
        if (seasonEpisode != null) {
            val season = seasonEpisode.groupValues[1].toIntOrNull()
            val episode = seasonEpisode.groupValues[2].toFloatOrNull()
            if (episode != null) return season to episode
        }

        val season = SEASON_GROUP_REGEX.find(stem)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val episode = KOREAN_EPISODE_REGEX.find(stem)?.groupValues?.getOrNull(1)?.toFloatOrNull()
            ?: EPISODE_TOKEN_REGEX.find(stem)?.groupValues?.getOrNull(1)?.toFloatOrNull()
            ?: HYPHEN_EPISODE_REGEX.find(stem)?.groupValues?.getOrNull(1)?.toFloatOrNull()
            ?: NUMBERED_FILE_REGEX.find(stem)?.groupValues?.getOrNull(1)?.toFloatOrNull()
            ?: return null
        return season to episode
    }

    private fun Float.toEpisodeLabel(): String =
        if (this % 1f == 0f) toInt().toString() else toString().trimEnd('0').trimEnd('.')

    private fun String.withoutTrailingMetadata(): String {
        var result = trim()
        while (true) {
            val cleaned = result.replace(TRAILING_METADATA_REGEX, "").trimEnd()
            if (cleaned == result) return result
            result = cleaned
        }
    }

    private fun TeldriveFile.subtitleLanguage(): String {
        val match = LANGUAGE_REGEX.find(name)?.groupValues?.getOrNull(1)?.lowercase()
        return when (match) {
            "ko", "kor", "korean" -> "ko"
            "en", "eng", "english" -> "en"
            "ja", "jpn", "japanese" -> "ja"
            "zh", "chi", "zho", "chinese" -> "zh"
            else -> "ko"
        }
    }

    private fun TeldriveFile.nameWithoutExtension(): String = name.substringBeforeLast('.', name)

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
        private const val DISPLAY_NAME_PREF = "teldrive_display_name"
        private const val API_URL_PREF = "teldrive_api_url"
        private const val API_KEY_PREF = "teldrive_api_key"
        private const val ROOT_FOLDER_PREF = "teldrive_root_folder_name"
        private const val ROOT_FOLDER_ID_PREF = "teldrive_root_folder_id"
        private const val ROOT_FOLDER_PICKER_PREF = "teldrive_root_folder_picker"
        private const val FOLDER_STRUCTURE_PREF = "teldrive_folder_structure"
        private const val FOLDER_STRUCTURE_FLAT = "flat"
        private const val FOLDER_STRUCTURE_STREAMER = "streamer"
        private const val FOLDER_ROLE_STREAMER = "streamer"
        private const val FOLDER_ROLE_ANIME = "anime"
        private val COVER_FILE_NAMES = listOf(
            "poster.jpg", "poster.jpeg", "poster.png", "poster.webp",
            "folder.jpg", "folder.jpeg", "folder.png", "folder.webp",
            "cover.jpg", "cover.jpeg", "cover.png", "cover.webp",
            "default.jpg", "default.jpeg", "default.png", "default.webp",
        )
        private val VIDEO_EXTENSIONS = setOf(
            "mkv", "mp4", "m4v", "webm", "avi", "mov", "wmv", "flv", "ts", "m2ts", "mpg", "mpeg", "ogv",
        )
        private val SUBTITLE_EXTENSIONS = setOf("srt", "ass", "ssa", "smi", "vtt")
        private val SEASON_GROUP_REGEX = Regex("""(?i)(?:^|\b|\s|\[|_|/|\\)(?:s|season\s*)(\d+)(?:\s|e|x|\||-|\.|\b|\]|_|/|\\|$)""")
        private val SPECIAL_FOLDER_REGEX = Regex("""(?i)(?:^|[\s._/\\-])(specials?|ova|oav|omake|recap|summary)(?:$|[\s._/\\-])""")
        private val SEASON_EPISODE_REGEX = Regex("""(?i)(?:^|[^A-Za-z0-9])S(\d{1,2})[ ._-]*E(\d{1,3}(?:\.\d{1,2})?)(?=$|[\s._()\[\]-]|v\d*(?=$|[\s._()\[\]-]))""")
        private val EPISODE_TOKEN_REGEX = Regex("""(?i)(?:^|[^A-Za-z0-9])(?:EP(?:ISODE)?|E)\.?[ ._-]*(\d{1,3}(?:\.\d{1,2})?)(?=$|[\s._()\[\]-]|v\d*(?=$|[\s._()\[\]-]))""")
        private val KOREAN_EPISODE_REGEX = Regex("""(\d{1,3}(?:\.\d{1,2})?)\s*화(?=$|[\s._()\[\]-])""")
        private val HYPHEN_EPISODE_REGEX = Regex("""(?:^|[\s._])-[\s]*(\d{1,3}(?:\.\d{1,2})?)(?=$|[\s._()\[\]])""")
        private val NUMBERED_FILE_REGEX = Regex("""^\s*(\d{1,3}(?:\.\d{1,2})?)(?=$|[\s._()\[\]-])""")
        private val LANGUAGE_REGEX = Regex("""(?i)(?:[._ -\[])(ko|kor|korean|en|eng|english|ja|jpn|japanese|zh|chi|zho|chinese)(?:[._ -\]]|$)""")
        private val TRAILING_METADATA_REGEX = Regex("""\s*(?:\([^()]*\)|\[[^\[\]]*\])\s*$""")
    }
}

class TeldriveFactory : eu.kanade.tachiyomi.animesource.AnimeSourceFactory {
    override fun createSources(): List<AnimeSource> {
        val first = Teldrive("1")
        val count = first.preferences.getString(
            Teldrive.EXTRA_SOURCES_COUNT_KEY,
            Teldrive.EXTRA_SOURCES_COUNT_DEFAULT,
        )?.toIntOrNull()?.coerceIn(1, 10) ?: 3
        return buildList(count) {
            add(first)
            for (index in 2..count) add(Teldrive(index.toString()))
        }
    }
}