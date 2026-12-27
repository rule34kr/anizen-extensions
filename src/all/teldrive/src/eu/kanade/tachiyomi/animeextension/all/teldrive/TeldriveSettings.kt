package eu.kanade.tachiyomi.animeextension.all.teldrive

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.Toast
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import keiyoushi.utils.addListPreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class TeldriveSettings(private val source: Teldrive) {
    fun setupPreferenceScreen(screen: PreferenceScreen) {
        if (source.suffix == "1") {
            screen.addListPreference(
                key = Teldrive.EXTRA_SOURCES_COUNT_KEY,
                default = Teldrive.EXTRA_SOURCES_COUNT_DEFAULT,
                title = "인스턴스 수",
                summary = "생성할 Teldrive 인스턴스 수입니다. 1~10개까지 설정할 수 있으며 변경 후 확장앱을 다시 시작해야 적용됩니다.",
                entries = (1..10).map { it.toString() },
                entryValues = (1..10).map { it.toString() },
                restartRequired = true,
            )
        }

        EditTextPreference(screen.context).apply {
            key = Teldrive.DISPLAY_NAME_PREF
            title = "인스턴스 이름"
            summary = "소스 목록에 표시할 이름입니다. 비워 두면 기본 인스턴스 번호를 사용합니다."
            dialogTitle = "인스턴스 이름"
            setDefaultValue(source.suffix)
        }.also(screen::addPreference)

        val rootFolderPreference = Preference(screen.context).apply {
            key = Teldrive.ROOT_FOLDER_PICKER_PREF
            title = "루트 폴더"
            summary = (source.preferences.getString(Teldrive.ROOT_FOLDER_PREF, "") ?: "")
                .ifBlank { "전체 폴더" }
            setOnPreferenceClickListener {
                showFolderPicker(screen.context, emptyList(), this)
                true
            }
        }

        EditTextPreference(screen.context).apply {
            key = Teldrive.API_URL_PREF
            title = "Teldrive API 주소"
            summary = "Teldrive API 기본 주소입니다. /api 경로까지 입력하세요. 예: https://example.com/api"
            dialogTitle = "Teldrive API 주소"
            setDefaultValue("")
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            }
            setOnPreferenceChangeListener { _, newValue ->
                val newUrl = (newValue as? String).orEmpty().trim().trimEnd('/')
                if (newUrl != source.apiBaseUrl) {
                    source.preferences.edit()
                        .remove(Teldrive.ROOT_FOLDER_ID_PREF)
                        .remove(Teldrive.ROOT_FOLDER_PREF)
                        .apply()
                    rootFolderPreference.summary = "전체 폴더"
                }
                true
            }
        }.also(screen::addPreference)

        EditTextPreference(screen.context).apply {
            key = Teldrive.API_KEY_PREF
            title = "API 키"
            summary = "Teldrive에서 발급한 API 키입니다. 요청 시 X-Api-Key 인증 헤더로 전송됩니다."
            dialogTitle = "API 키"
            setDefaultValue("")
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
        }.also(screen::addPreference)

        rootFolderPreference.also(screen::addPreference)

        screen.addListPreference(
            key = Teldrive.FOLDER_STRUCTURE_PREF,
            default = Teldrive.FOLDER_STRUCTURE_FLAT,
            title = "폴더 구조",
            summary = "이 인스턴스에서 Teldrive 폴더를 표시하는 방식을 선택합니다. 탐색기 구조에서는 스트리머 항목의 Recommendations에서 작품 폴더를 선택합니다.",
            entries = listOf("Jellyfin 구조", "탐색기 구조"),
            entryValues = listOf(Teldrive.FOLDER_STRUCTURE_FLAT, Teldrive.FOLDER_STRUCTURE_STREAMER),
        )
    }

    private fun showFolderPicker(
        context: Context,
        folderStack: List<TeldriveFile>,
        rootPreference: Preference,
    ) {
        if (source.apiBaseUrl.isBlank() || source.apiKey.isBlank()) {
            Toast.makeText(context, "먼저 Teldrive API 주소와 API 키를 입력하세요.", Toast.LENGTH_LONG).show()
            return
        }

        source.settingsScope.launch {
            val folders = try {
                withContext(Dispatchers.IO) {
                    source.listFolderFiles(folderStack.lastOrNull()?.id)
                        .filter { it.kind == "folder" && it.status == "active" }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Toast.makeText(
                    context,
                    "폴더 목록을 불러오지 못했습니다: ${error.message ?: "알 수 없는 오류"}",
                    Toast.LENGTH_LONG,
                ).show()
                return@launch
            }

            showFolderPickerDialog(context, folderStack, folders, rootPreference)
        }
    }

    private fun showFolderPickerDialog(
        context: Context,
        folderStack: List<TeldriveFile>,
        folders: List<TeldriveFile>,
        rootPreference: Preference,
    ) {
        val labels = buildList {
            if (folderStack.isNotEmpty()) add(".. (상위 폴더)")
            addAll(folders.map { "폴더 · ${it.name}" })
        }.toTypedArray()
        val currentPath = folderStack.joinToString("/") { it.name }

        AlertDialog.Builder(context)
            .setTitle("루트 폴더 선택 · " + currentPath.ifBlank { "드라이브 최상위" })
            .setItems(labels) { _, which ->
                val parentOffset = if (folderStack.isEmpty()) 0 else 1
                if (parentOffset == 1 && which == 0) {
                    showFolderPicker(context, folderStack.dropLast(1), rootPreference)
                } else {
                    folders.getOrNull(which - parentOffset)?.let { folder ->
                        showFolderPicker(context, folderStack + folder, rootPreference)
                    }
                }
            }
            .setPositiveButton("현재 폴더 선택") { _, _ ->
                val selected = folderStack.lastOrNull()
                source.preferences.edit().apply {
                    if (selected == null) remove(Teldrive.ROOT_FOLDER_ID_PREF)
                    else putString(Teldrive.ROOT_FOLDER_ID_PREF, selected.id)
                    putString(Teldrive.ROOT_FOLDER_PREF, selected?.name.orEmpty())
                }.apply()

                rootPreference.summary = selected?.name ?: "전체 폴더"
                Toast.makeText(context, "루트 폴더를 저장했습니다.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("취소", null)
            .show()
    }
}
