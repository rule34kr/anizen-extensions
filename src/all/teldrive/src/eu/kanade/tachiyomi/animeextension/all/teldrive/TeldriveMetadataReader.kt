package eu.kanade.tachiyomi.animeextension.all.teldrive

import eu.kanade.tachiyomi.animesource.model.SAnime
import org.jsoup.nodes.Document

internal data class TeldriveEpisodeMetadata(
    val title: String?,
    val plot: String?,
)

internal class TeldriveMetadataReader(
    private val readDocument: suspend (TeldriveFile) -> Document?,
    private val contentUrl: (TeldriveLink) -> String,
) {
    fun applyFolderCover(anime: SAnime, files: List<TeldriveFile>, folderId: String) {
        val cover = Teldrive.COVER_FILE_NAMES.firstNotNullOfOrNull { preferredName ->
            files.firstOrNull { file ->
                file.kind == "file" &&
                    file.name.equals(preferredName, ignoreCase = true) &&
                    file.belongsTo(folderId)
            }
        }
        cover?.let { anime.thumbnail_url = contentUrl(it.toLink()) }
    }

    suspend fun applyNfoMetadata(
        anime: SAnime,
        files: List<TeldriveFile>,
        folderId: String,
    ): SAnime {
        applyFolderCover(anime, files, folderId)

        val preferredNames = listOf("tvshow.nfo", "movie.nfo", "season.nfo")
        val nfo = preferredNames.firstNotNullOfOrNull { preferredName ->
            files.firstOrNull { file ->
                file.kind == "file" &&
                    file.name.equals(preferredName, ignoreCase = true) &&
                    file.belongsTo(folderId)
            }
        } ?: files.firstOrNull { file ->
            file.kind == "file" &&
                file.name.endsWith(".nfo", ignoreCase = true) &&
                file.belongsTo(folderId)
        } ?: return anime

        val document = readDocument(nfo) ?: return anime

        document.textOf("title")?.let { anime.title = it }
        document.textOf("plot")?.let { anime.description = it }
        document.textsOf("genre")
            .distinct()
            .takeIf { it.isNotEmpty() }
            ?.let { anime.genre = it.joinToString() }
        document.textsOf("studio")
            .distinct()
            .takeIf { it.isNotEmpty() }
            ?.let { anime.author = it.joinToString() }

        document.textOf("status")?.lowercase()?.let { status ->
            anime.status = when (status) {
                "ended", "completed" -> SAnime.COMPLETED
                "continuing", "ongoing" -> SAnime.ONGOING
                else -> anime.status
            }
        }

        return anime
    }

    fun findEpisodeNfo(
        filesByName: Map<String, List<TeldriveFile>>,
        video: TeldriveFile,
    ): TeldriveFile? {
        val nfoName = "${video.name.substringBeforeLast('.', video.name)}.nfo".lowercase()
        return filesByName[nfoName]?.firstOrNull { file ->
            file.parentId == video.parentId || file.parentId == null || video.parentId == null
        }
    }

    suspend fun readEpisodeMetadata(file: TeldriveFile?): TeldriveEpisodeMetadata? {
        file ?: return null
        val document = readDocument(file) ?: return null
        return TeldriveEpisodeMetadata(
            title = document.textOf("title"),
            plot = document.textOf("plot"),
        )
    }

    private fun TeldriveFile.belongsTo(folderId: String): Boolean =
        parentId == folderId || parentId == null

    private fun Document.textOf(tag: String): String? =
        selectFirst(tag)?.text()?.trim()?.takeIf { it.isNotBlank() }

    private fun Document.textsOf(tag: String): List<String> =
        select(tag).mapNotNull { it.text().trim().takeIf(String::isNotBlank) }
}
