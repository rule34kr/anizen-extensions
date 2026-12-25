package eu.kanade.tachiyomi.animeextension.all.teldrive

import kotlinx.serialization.Serializable

@Serializable
class TeldriveFilesResponse(
    val items: List<TeldriveFile> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
class TeldriveFile(
    val id: String,
    val name: String,
    val kind: String,
    val mimeType: String? = null,
    val size: Long? = null,
    val encryption: Boolean = false,
    val status: String = "active",
    val parentId: String? = null,
    val parentPath: String? = null,
) {
    fun toLink() = TeldriveLink(
        id = id,
        name = name,
        kind = kind,
        size = size,
        encrypted = encryption,
        parentId = parentId,
        parentPath = parentPath,
    )
}

@Serializable
class TeldriveLink(
    val id: String,
    val name: String,
    val kind: String,
    val size: Long? = null,
    val encrypted: Boolean = false,
    val parentId: String? = null,
    val parentPath: String? = null,
    val folderRole: String? = null,
) {
    fun withFolderRole(role: String) = TeldriveLink(
        id = id,
        name = name,
        kind = kind,
        size = size,
        encrypted = encrypted,
        parentId = parentId,
        parentPath = parentPath,
        folderRole = role,
    )
}
