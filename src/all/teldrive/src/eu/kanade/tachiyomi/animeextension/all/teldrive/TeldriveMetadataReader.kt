package eu.kanade.tachiyomi.animeextension.all.teldrive

import eu.kanade.tachiyomi.animesource.model.SAnime
import org.jsoup.nodes.Document

internal data class TeldriveEpisodeMetadata(val title: String?, val plot: String?)

internal class TeldriveMetadataReader(
    private val readDocument: suspend (TeldriveFile) -> Document?,
    private val contentUrl: (TeldriveLink) -> String,
) {
    fun applyFolderCover(anime: SAnime, files: List<TeldriveFile>, folderId: String) {
        val cover = Teldrive.COVER_FILE_NAMES.firstNotNullOfOrNull { preferred ->
            files.firstOrNull { it.kind == "file" && it.name.equals(preferred, true) && (it.parentId == folderId || it.parentId == null) }
        }
        cover?.let { anime.thumbnail_url = contentUrl(it.toLink()) }
    }

    suspend fun applyNfoMetadata(anime: SAnime, files: List<TeldriveFile>, folderId: String): SAnime {
        applyFolderCover(anime, files, folderId)
        val preferred = listOf("tvshow.nfo", "movie.nfo", "season.nfo")
        val nfo = preferred.firstNotNullOfOrNull { name ->
            files.firstOrNull { it.name.equals(name, true) && (it.parentId == folderId || it.parentId == null) }
        } ?: files.firstOrNull { it.name.endsWith(".nfo", true) && (it.parentId == folderId || it.parentId == null) } ?: return anime
        val document = readDocument(nfo) ?: return anime
        document.textOf("title")?.let { anime.title = it }
        document.textOf("plot")?.let { anime.description = it }
        document.select("genre").map { it.text().trim() }.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { anime.genre = it.distinct().joinToString() }
        document.select("studio").map { it.text().trim() }.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { anime.author = it.distinct().joinToString() }
        document.textOf("status")?.let {
            anime.status = when (it.lowercase()) {
                "ended", "completed" -> SAnime.COMPLETED
                "continuing", "ongoing" -> SAnime.ONGOING
                else -> anime.status
            }
        }
        return anime
    }

    fun findEpisodeNfo(filesByName: Map<String, List<TeldriveFile>>, video: TeldriveFile): TeldriveFile? {
        val name = "${video.name.substringBeforeLast('.', video.name)}.nfo"
        return filesByName[name.lowercase()]?.firstOrNull { it.parentId == video.parentId || it.parentId == null || video.parentId == null }
    }

    suspend fun readEpisodeMetadata(file: TeldriveFile?): TeldriveEpisodeMetadata? {
        file ?: return null
        val document = readDocument(file) ?: return null
        return TeldriveEpisodeMetadata(document.textOf("title"), document.textOf("plot"))
    }

    private fun Document.textOf(tag: String): String? = selectFirst(tag)?.text()?.trim()?.takeIf { it.isNotBlank() }
}
