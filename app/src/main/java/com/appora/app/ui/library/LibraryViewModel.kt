package com.appora.app.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appora.app.R
import com.appora.app.data.db.LibraryEntity
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.repo.DownloadFolderInfo
import com.appora.app.di.AppContainer
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LibrarySort { NAME, DATE, SIZE }
enum class LibraryFilter { ALL, DECRYPTED, ENCRYPTED }

/**
 * The list pipeline. Everything that shapes WHAT is shown, deliberately kept
 * free of anything that changes WHILE the user looks at the list: selection,
 * messages and import progress live in [LibraryChromeState], so a selection
 * tap or an import progress step never re-runs this pipeline (a re-filter
 * and re-sort of every package) and never re-emits the list.
 *
 * [loaded] is false only before the database's first emission reached the
 * screen — the difference between "nothing here yet" (show nothing for a
 * frame or two) and "the Library is empty" (the empty state), which removes
 * the empty-state flash that used to sit on top of every cold open.
 */
data class LibraryListState(
    val items: List<LibraryEntity> = emptyList(),
    val visible: List<LibraryEntity> = emptyList(),
    val query: String = "",
    val sort: LibrarySort = LibrarySort.DATE,
    val filter: LibraryFilter = LibraryFilter.ALL,
    val loaded: Boolean = false
)

/**
 * The light state: everything that changes often and cheaply while the list
 * on screen stays exactly as it is — which packages are selected, whether
 * selection mode is on, import progress, one-shot messages and the download
 * folder. Holding these outside the list pipeline is what keeps selection
 * taps and background progress from ever recomposing the list.
 */
data class LibraryChromeState(
    /** Packages selected in the multi-selection; empty when the mode is off. */
    val selected: Set<String> = emptySet(),
    /** True while multi-selection is active (a long-press starts it). */
    val selectionMode: Boolean = false,
    /** True while the files the user picked are being imported. */
    val importing: Boolean = false,
    /** "done / total" while an import runs. */
    val importProgress: String? = null,
    /** The folder finished downloads are saved to. */
    val downloadFolder: DownloadFolderInfo = DownloadFolderInfo(),
    val message: String? = null,
    val error: ApporaException? = null
)

/**
 * Filters and sorts the Library exactly once per input change. Pure, so the
 * rules are unit-tested without a database: matching by file name, app name
 * or bundle id, the DRM filter (unknown packages stay visible in every
 * filter), and the three sorts.
 */
internal fun computeVisible(
    items: List<LibraryEntity>,
    text: String,
    filterMode: LibraryFilter,
    sortMode: LibrarySort
): List<LibraryEntity> {
    return items.asSequence()
        .filter { item ->
            val matchesText = text.isBlank() ||
                item.fileName.contains(text, ignoreCase = true) ||
                item.appName.contains(text, ignoreCase = true) ||
                item.bundleId.contains(text, ignoreCase = true)
            val matchesFilter = when (filterMode) {
                LibraryFilter.ALL -> true
                // A specific filter shows only packages PROVEN to be in that
                // state; a package whose state was never read (null) is not
                // "decrypted" and does not claim to be — it stays visible
                // under ALL until its state is read.
                LibraryFilter.DECRYPTED -> item.encrypted == false
                LibraryFilter.ENCRYPTED -> item.encrypted == true
            }
            matchesText && matchesFilter
        }
        .sortedWith(
            when (sortMode) {
                LibrarySort.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.appName.ifBlank { it.fileName } }
                LibrarySort.DATE -> compareByDescending { it.importedAt }
                LibrarySort.SIZE -> compareByDescending { it.sizeBytes }
            }
        )
        .toList()
}

class LibraryViewModel(private val container: AppContainer) : ViewModel() {

    private val query = MutableStateFlow("")
    private val sort = MutableStateFlow(LibrarySort.DATE)
    private val filter = MutableStateFlow(LibraryFilter.ALL)
    private val local = MutableStateFlow(LibraryChromeState())

    /**
     * The heavy pipeline: it runs only when its four inputs change (a new
     * list from Room, a query, a sort, a filter), never when selection or
     * progress changes, and always off the main thread.
     */
    val listState: StateFlow<LibraryListState> = combine(
        container.libraryRepository.items,
        query,
        sort,
        filter
    ) { items, text, sortMode, filterMode ->
        LibraryListState(
            items = items,
            visible = computeVisible(items, text, filterMode, sortMode),
            query = text,
            sort = sortMode,
            filter = filterMode,
            loaded = true
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryListState())

    /**
     * The light state. Only the download folder is merged in — a flow that
     * changes when the user switches folders, a few times ever — so a change
     * here can never cost any list work.
     */
    val chromeState: StateFlow<LibraryChromeState> = local
        .combine(container.downloadRepository.downloadFolder) { state, folder ->
            state.copy(downloadFolder = folder)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), local.value)

    init {
        // Nothing heavy starts before the first list emission has reached
        // the screen: the folder scan and the DRM-state backfill wait for
        // the list, so the opening frames render with zero background work
        // competing with them. (first{} subscribes itself, which starts the
        // pipeline even before the UI does.)
        viewModelScope.launch {
            runCatching { listState.first { it.loaded } }
            // The folder is scanned when the screen opens: packages that
            // finished, appeared or vanished while nobody looked are picked
            // up here, on top of the scan at app start.
            runCatching { container.libraryRepository.syncWithDownloadFolder() }
            // DRM states saved before the inspector could read them (or by
            // an older app version) catch up here, in the background: every
            // card that can show its encryption pill then shows it.
            runCatching { container.libraryRepository.refreshUnknownEncryption() }
        }
    }

    /**
     * Reads the selection mode for a click handler, at click time — a row's
     * tap callback must not capture recomposing state (a fresh capture per
     * recomposition would defeat memoization and re-compose every row).
     */
    fun isSelecting(): Boolean = local.value.selectionMode

    /** Imports every package the user picked, one file at a time. */
    fun import(uris: List<Uri>) {
        if (uris.isEmpty() || local.value.importing) return
        viewModelScope.launch {
            local.update { it.copy(importing = true, importProgress = null, error = null) }
            try {
                val result = container.libraryRepository.import(uris) { done, total ->
                    local.update { it.copy(importProgress = "$done / $total") }
                }
                val context = container.context
                val summary = context.getString(
                    R.string.library_import_summary,
                    result.imported.size,
                    result.duplicates,
                    result.skipped,
                    result.failed.size
                )
                val message = if (result.failed.isEmpty()) {
                    summary
                } else {
                    summary + "\n" + context.getString(
                        R.string.library_import_failed_list,
                        result.failed.joinToString(", ")
                    )
                }
                local.update { it.copy(importing = false, importProgress = null, message = message) }
            } catch (cancelled: CancellationException) {
                local.update { it.copy(importing = false, importProgress = null) }
                throw cancelled
            } catch (error: Exception) {
                local.update {
                    it.copy(
                        importing = false,
                        importProgress = null,
                        error = ApporaException.fromEngine(error.message ?: "Import failed")
                    )
                }
            }
        }
    }

    fun rename(id: String, newName: String) {
        viewModelScope.launch {
            try {
                val name = container.libraryRepository.rename(id, newName)
                local.update { it.copy(message = "Renamed to $name") }
            } catch (error: ApporaException) {
                local.update { it.copy(error = error) }
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            val item = container.libraryRepository.get(id)
            container.libraryRepository.delete(id)
            local.update {
                it.copy(
                    message = if (item?.source == com.appora.app.data.repo.LibraryRepository.SOURCE_IMPORT) {
                        "Removed from the Library; the file itself was kept"
                    } else {
                        "File deleted"
                    }
                )
            }
        }
    }

    fun export(id: String, destination: Uri) {
        viewModelScope.launch {
            val item = container.libraryRepository.get(id) ?: return@launch
            try {
                container.libraryRepository.export(item, destination)
                local.update { it.copy(message = "Exported ${item.fileName}") }
            } catch (error: ApporaException) {
                local.update { it.copy(error = error) }
            }
        }
    }

    /** Makes the folder chosen in the system picker the download folder. */
    fun pickDownloadFolder(uri: Uri) {
        viewModelScope.launch {
            val kept = try {
                container.downloadRepository.setDownloadFolder(uri)
            } catch (error: Exception) {
                ApporaLog.e("LIBRARY", "could not adopt the download folder", error)
                false
            }
            local.update {
                it.copy(
                    message = if (kept) {
                        "Downloads will be saved to the chosen folder"
                    } else {
                        "Appora could not keep access to that folder. Choose another folder."
                    }
                )
            }
        }
    }

    /** Saves downloads to the device's Download folder again. */
    fun resetDownloadFolder() {
        viewModelScope.launch {
            container.downloadRepository.resetDownloadFolder()
            local.update { it.copy(message = "Downloads will be saved to Download/Appora") }
        }
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun setSort(value: LibrarySort) {
        sort.value = value
    }

    fun setFilter(value: LibraryFilter) {
        filter.value = value
    }

    // ---- Multi-selection ----------------------------------------------------

    /**
     * Starts the multi-selection with this package as its first member. A
     * long-press on a row is the entry point; taps then toggle rows until
     * the selection is left (back, clearing it, or emptying it).
     */
    fun beginSelection(id: String) {
        local.update { it.copy(selectionMode = true, selected = setOf(id)) }
    }

    /** Toggles one package; a selection that becomes empty leaves the mode. */
    fun toggleSelection(id: String) {
        local.update { state ->
            val selected = if (id in state.selected) state.selected - id else state.selected + id
            state.copy(selected = selected, selectionMode = selected.isNotEmpty())
        }
    }

    fun clearSelection() {
        local.update { it.copy(selectionMode = false, selected = emptySet()) }
    }

    /** Deletes every selected package and leaves the selection mode. */
    fun deleteSelected() {
        val ids = local.value.selected.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            container.libraryRepository.deleteAll(ids)
            local.update {
                it.copy(
                    selectionMode = false,
                    selected = emptySet(),
                    message = container.context
                        .getString(R.string.library_batch_delete_done, ids.size)
                )
            }
        }
    }

    /** Removes the selected entries without touching any file. */
    fun removeSelected() {
        val ids = local.value.selected.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            container.libraryRepository.removeEntries(ids)
            local.update {
                it.copy(
                    selectionMode = false,
                    selected = emptySet(),
                    message = container.context
                        .getString(R.string.library_batch_remove_done, ids.size)
                )
            }
        }
    }

    fun consumeMessage() {
        local.update { it.copy(message = null) }
    }

    fun consumeError() {
        local.update { it.copy(error = null) }
    }
}
