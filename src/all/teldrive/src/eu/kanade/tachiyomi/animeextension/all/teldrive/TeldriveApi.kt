package eu.kanade.tachiyomi.animeextension.all.teldrive

import java.io.IOException
import keiyoushi.utils.parseAs
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrl

internal class TeldriveApi(
    private val baseUrl: () -> String,
    private val headers: () -> Headers,
    private val checkConfiguration: () -> Unit,
    private val request: suspend (HttpUrl, Headers) -> Response,
) {
    suspend fun listAllFiles(parentId: String): List<TeldriveFile> =
        listFiles(scope = "recursive", parentId = parentId)

    suspend fun listFolderFiles(parentId: String?): List<TeldriveFile> =
        listFiles(scope = "folder", parentId = parentId)

    private suspend fun listFiles(scope: String, parentId: String?): List<TeldriveFile> {
        val files = mutableListOf<TeldriveFile>()
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null

        while (true) {
            val response = requestFiles(scope, parentId, cursor = cursor)
            files += response.items

            val nextCursor = response.nextCursor?.takeIf { it.isNotBlank() } ?: break
            if (!seenCursors.add(nextCursor)) {
                throw IOException("Teldrive API가 반복되는 페이지 커서를 반환했습니다.")
            }
            cursor = nextCursor
        }

        return files
    }

    suspend fun requestFiles(
        scope: String,
        parentId: String?,
        search: String? = null,
        cursor: String? = null,
    ): TeldriveFilesResponse {
        checkConfiguration()
        val url = baseUrl().toHttpUrl().newBuilder()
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

        return request(url, headers()).use { response ->
            if (!response.isSuccessful) {
                val message = runCatching { response.body.string() }.getOrDefault("")
                throw IOException(
                    "Teldrive API 오류 (${response.code}): ${message.ifBlank { "요청에 실패했습니다." }}",
                )
            }
            response.parseAs<TeldriveFilesResponse>()
        }
    }
}
