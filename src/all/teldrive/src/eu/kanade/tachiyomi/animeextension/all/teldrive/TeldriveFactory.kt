package eu.kanade.tachiyomi.animeextension.all.teldrive

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.AnimeSourceFactory

class TeldriveFactory : AnimeSourceFactory {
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
