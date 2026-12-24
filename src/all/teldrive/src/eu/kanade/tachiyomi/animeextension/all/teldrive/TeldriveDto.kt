package eu.kanade.tachiyomi.animeextension.all.teldrive

import kotlinx.serialization.Serializable

@Serializable
data class TeldriveFilesResponse(
    val items: List<TeldriveFile> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class TeldriveFile(
    val id: String,
    val name: String,
    val kind: String,
    val mimeType: String? = null,
    val size: Long? = null,
    val encryption: Boolean = false,
    val status: String = "active",
    val parentPath: String? = null,
) {
    fun toLink() = TeldriveLink(
        id = id,
        name = name,
        kind = kind,
        size = size,
        encrypted = encryption,
        parentPath = parentPath,
    )
}

@Serializable
data class TeldriveLink(
    val id: String,
    val name: String,
    val kind: String,
    val size: Long? = null,
    val encrypted: Boolean = false,
    val parentPath: String? = null,
)
