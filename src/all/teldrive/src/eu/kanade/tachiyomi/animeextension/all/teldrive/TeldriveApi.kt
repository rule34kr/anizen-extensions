package eu.kanade.tachiyomi.animeextension.all.teldrive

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
    suspend fun listAllFiles(parentId: String): List<TeldriveFile> {
        val result = mutableListOf<TeldriveFile>()
        var cursor: String? = null
        val seenCursors = mutableSetOf<String>()
        do {
            if (cursor != null && !seenCursors.add(cursor)) {
                throw Exception("Teldrive API가 반복되는 페이지 커서를 반환했습니다.")
            }
            val response = requestFiles("recursive", parentId, cursor = cursor)
            result += response.items
            cursor = response.nextCursor
        } while (cursor != null)
        return result
    }

    suspend fun listFolderFiles(parentId: String?): List<TeldriveFile> {
        val result = mutableListOf<TeldriveFile>()
        var cursor: String? = null
        val seenCursors = mutableSetOf<String>()
        do {
            if (cursor != null && !seenCursors.add(cursor)) {
                throw Exception("Teldrive API가 반복되는 페이지 커서를 반환했습니다.")
            }
            val response = requestFiles("folder", parentId, cursor = cursor)
            result += response.items
            cursor = response.nextCursor
        } while (cursor != null)
        return result
    }

    suspend fun requestFiles(scope: String, parentId: String?, search: String? = null, cursor: String? = null): TeldriveFilesResponse {
        checkConfiguration()
        val url = baseUrl().toHttpUrl().newBuilder()
            .addPathSegment("v1").addPathSegment("files")
            .addQueryParameter("scope", scope).addQueryParameter("status", "active")
            .addQueryParameter("sort", "name").addQueryParameter("order", "asc")
            .addQueryParameter("limit", "2000")
            .apply {
                parentId?.let { addQueryParameter("parentId", it) }
                search?.let { addQueryParameter("search", it) }
                cursor?.let { addQueryParameter("cursor", it) }
            }.build()
        return request(url, headers()).use { response ->
            if (!response.isSuccessful) {
                val message = runCatching { response.body.string() }.getOrDefault("")
                throw Exception("Teldrive API 오류 (${response.code}): ${message.ifBlank { "요청에 실패했습니다." }}")
            }
            response.parseAs<TeldriveFilesResponse>()
        }
    }
}
