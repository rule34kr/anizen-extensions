package eu.kanade.tachiyomi.animeextension.all.teldrive

internal class TeldriveEpisodeParser {
    fun TeldriveFile.isVideo(): Boolean {
        val extension = name.substringAfterLast('.', "").lowercase()
        return mimeType?.startsWith("video/", ignoreCase = true) == true || extension in VIDEO_EXTENSIONS
    }

    fun TeldriveFile.isSubtitle(): Boolean = name.substringAfterLast('.', "").lowercase() in SUBTITLE_EXTENSIONS

    fun TeldriveFile.episodeNumber(): Float? = episodeNumberFrom(name)?.second

    fun TeldriveFile.seasonFolderMarker(): String? {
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

    fun TeldriveFile.seasonGroupOrder(): Pair<Int, Int> {
        val ownSeason = SEASON_GROUP_REGEX.find(name)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val pathSeason = seasonFolderMarker()?.removePrefix("Season ")?.toIntOrNull()
        val season = ownSeason ?: pathSeason
        if (season != null && season > 0) return 0 to season
        if (season == 0 || SPECIAL_FOLDER_REGEX.containsMatchIn(name) || seasonFolderMarker() == "Season 0") return 1 to 0
        return 2 to 0
    }

    fun TeldriveFile.matchesEpisode(videoName: String): Boolean {
        if (videoName.normalizedSubtitleStem() == nameWithoutExtension().normalizedSubtitleStem()) {
            return true
        }
        val videoEpisode = episodeNumberFrom(videoName) ?: return false
        val subtitleEpisode = episodeNumberFrom(name) ?: return false
        if (videoEpisode.second != subtitleEpisode.second) return false
        return videoEpisode.first == null || subtitleEpisode.first == null || videoEpisode.first == subtitleEpisode.first
    }

    fun String.normalizedSubtitleStem(): String {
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

    fun episodeNumberFrom(fileName: String): Pair<Int?, Float>? {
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

    fun Float.toEpisodeLabel(): String =
        if (this % 1f == 0f) toInt().toString() else toString().trimEnd('0').trimEnd('.')

    fun TeldriveFile.subtitleLanguage(): String {
        val match = LANGUAGE_REGEX.find(name)?.groupValues?.getOrNull(1)?.lowercase()
        return when (match) {
            "ko", "kor", "korean" -> "ko"
            "en", "eng", "english" -> "en"
            "ja", "jpn", "japanese" -> "ja"
            "zh", "chi", "zho", "chinese" -> "zh"
            else -> "ko"
        }
    }

    fun TeldriveFile.nameWithoutExtension(): String = name.substringBeforeLast('.', name)

    fun isSpecial(fileName: String): Boolean = SPECIAL_FOLDER_REGEX.containsMatchIn(fileName)

    fun seasonNumber(fileName: String): Int? =
        SEASON_GROUP_REGEX.find(fileName)?.groupValues?.getOrNull(1)?.toIntOrNull()


    companion object {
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
