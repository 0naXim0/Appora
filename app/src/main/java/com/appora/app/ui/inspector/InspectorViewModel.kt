package com.appora.app.ui.inspector

import android.net.Uri
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appora.app.data.db.LibraryEntity
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.ipa.IpaStorage
import com.appora.app.data.plist.CompatibilityReport
import com.appora.app.data.plist.IpaInspector
import com.appora.app.data.plist.IpaMetadata
import com.appora.app.di.AppContainer
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InspectorUiState(
    val item: LibraryEntity? = null,
    /** Location of the package being shown; also set for a file that is not in the Library. */
    val location: String? = null,
    val metadata: IpaMetadata? = null,
    val report: CompatibilityReport? = null,
    val targetIos: String = "17.0",
    val loading: Boolean = false,
    val error: ApporaException? = null,
    val message: String? = null,
    /** Full-file SHA-256; computed on demand only (see [InspectorViewModel.computeChecksum]). */
    val fullChecksum: String? = null,
    val checksumRunning: Boolean = false
)

class InspectorViewModel(
    private val container: AppContainer,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val itemId: String? = savedStateHandle.get<String>("itemId")
    private val initialPath: String? = savedStateHandle.get<String>("path")

    private val state = MutableStateFlow(InspectorUiState())
    val uiState: StateFlow<InspectorUiState> = state.asStateFlow()

    private val inspector = IpaInspector()

    init {
        if (itemId != null) {
            load(itemId = itemId)
        } else if (!initialPath.isNullOrBlank()) {
            load(path = initialPath)
        }
    }

    /** Reads a package of the Library, or a file at [path] that is not in the Library. */
    fun load(itemId: String? = this.itemId, path: String? = this.initialPath) {
        viewModelScope.launch {
            state.update { it.copy(loading = true, error = null) }
            try {
                val item = when {
                    itemId != null -> container.libraryRepository.get(itemId)
                    !path.isNullOrBlank() -> standaloneItem(path)
                    else -> null
                } ?: throw ApporaException(ErrorKind.ENGINE, "IPA file not found")
                show(item, container.libraryRepository.inspect(item))
            } catch (error: ApporaException) {
                state.update { it.copy(loading = false, error = error) }
            } catch (error: Exception) {
                state.update {
                    it.copy(
                        loading = false,
                        error = ApporaException(ErrorKind.CORRUPT, error.message ?: "Cannot read IPA")
                    )
                }
            }
        }
    }

    /** Imports the packages the user picked and shows the first one that was added. */
    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            state.update { it.copy(loading = true, error = null) }
            try {
                val result = container.libraryRepository.import(uris)
                val item = result.imported.firstOrNull()
                    ?: throw ApporaException(
                        ErrorKind.ENGINE,
                        when {
                            // A read failure is not a verdict on the file: the
                            // package may be a perfectly good IPA that a
                            // provider refused to hand over just now.
                            result.failed.isNotEmpty() ->
                                "The file could not be read: ${result.failed.joinToString()}"
                            result.skipped > 0 -> "The selected file is not an IPA package"
                            result.duplicates > 0 -> "This package is already in your Library"
                            else -> "The file could not be read"
                        }
                    )
                show(item, container.libraryRepository.inspect(item))
            } catch (error: ApporaException) {
                state.update { it.copy(loading = false, error = error) }
            } catch (error: Exception) {
                state.update {
                    it.copy(
                        loading = false,
                        error = ApporaException(ErrorKind.CORRUPT, error.message ?: "Cannot import IPA")
                    )
                }
            }
        }
    }

    /**
     * Computes the full-file SHA-256 of the shown package. The listing itself
     * stays instant with a fast content sample (the Library scans packages
     * constantly); the exact hash is this one tap away for whoever needs it.
     */
    fun computeChecksum() {
        val item = state.value.item ?: return
        if (state.value.checksumRunning) return
        viewModelScope.launch {
            state.update { it.copy(checksumRunning = true) }
            try {
                val checksum = withContext(Dispatchers.IO) {
                    IpaStorage.open(container.context, item.filePath).use { reader -> inspector.fullSha256(reader) }
                }
                state.update { it.copy(checksumRunning = false, fullChecksum = checksum) }
            } catch (error: Exception) {
                state.update { it.copy(checksumRunning = false) }
                ApporaLog.w("INSPECTOR", "full checksum failed: ${error.message}")
            }
        }
    }

    private fun show(item: LibraryEntity, metadata: IpaMetadata?) {
        if (metadata == null) throw ApporaException(ErrorKind.ENGINE, "IPA file not found")
        // A live inspection just read a DRM state the card does not know
        // yet: write it back so the pill on the Library card appears without
        // waiting for the background backfill.
        val resolvedEncryption = metadata.encrypted
        if (resolvedEncryption != null && item.encrypted == null) {
            viewModelScope.launch {
                runCatching {
                    container.libraryRepository.applyEncryption(item.id, resolvedEncryption)
                }.onFailure {
                    ApporaLog.w("INSPECTOR", "could not save the DRM state of ${item.fileName}: ${it.message}")
                }
            }
        }
        state.update {
            it.copy(
                item = item,
                location = item.filePath,
                metadata = metadata,
                report = inspector.evaluate(metadata, it.targetIos),
                loading = false,
                // The checksum of the previous file never belongs to this one.
                fullChecksum = null,
                checksumRunning = false
            )
        }
    }

    /** A file path or document URI that is not registered in the Library. */
    private fun standaloneItem(path: String): LibraryEntity = LibraryEntity(
        id = "",
        fileName = path.substringAfterLast('/'),
        filePath = path,
        appName = "",
        bundleId = "",
        version = "",
        build = "",
        minOs = "",
        platform = "",
        architectures = emptyList(),
        deviceFamilies = emptyList(),
        sizeBytes = 0,
        sha256 = "",
        downloadedAt = null,
        importedAt = 0,
        source = ""
    )

    fun setTargetIos(value: String) {
        val filtered = value.filter { it.isDigit() || it == '.' }.take(8)
        state.update { it.copy(targetIos = filtered) }
        state.value.metadata?.let { metadata ->
            state.update { it.copy(report = inspector.evaluate(metadata, filtered)) }
        }
    }

    fun consumeMessage() {
        state.update { it.copy(message = null) }
    }

    fun consumeError() {
        state.update { it.copy(error = null) }
    }
}
