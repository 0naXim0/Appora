package com.appora.app.ui.library

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appora.app.R
import com.appora.app.data.db.LibraryEntity
import com.appora.app.data.repo.LibraryRepository
import com.appora.app.ui.appViewModel
import com.appora.app.ui.components.AppIcon
import com.appora.app.ui.components.ApporaTopBar
import com.appora.app.ui.components.ConfirmDialog
import com.appora.app.ui.components.DownloadFolderSetting
import com.appora.app.ui.components.EmptyState
import com.appora.app.ui.components.OutlinedPill
import com.appora.app.ui.components.SearchField
import com.appora.app.ui.components.SelectionBar
import com.appora.app.ui.components.TextInputDialog
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.formatDate
import com.appora.app.ui.components.formatFileSize
import com.appora.app.ui.components.floatingBarBottomPadding
import com.appora.app.ui.components.selectionBarListExtra
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.rememberContainer
import com.appora.app.ui.theme.Success
import com.appora.app.ui.theme.Warning

/**
 * The Library.
 *
 * Performance architecture (this screen is the reason the list pipeline and
 * the chrome state are separate):
 *
 * - The screen collects the two states of [LibraryViewModel] as STATE
 *   OBJECTS, not values. The list content passes the chrome state object
 *   DOWN without reading it, so a selection tap or an import progress step
 *   never re-runs the list pipeline and never re-registers the list items;
 *   each row derives its own selected flag from that state
 *   ([derivedStateOf]), so exactly the rows whose flag flipped recompose.
 * - Every callback handed to a row is remembered ONCE per screen and takes
 *   the item as its argument; nothing captures a recomposing state, so
 *   memoization holds and untouched rows skip recomposition entirely.
 * - The floating selection bar respects the pill navigation's footprint and
 *   the keyboard ([floatingBarBottomPadding] + [imePadding]) — it can never
 *   end up underneath the navigation controls.
 */
@Composable
fun LibraryScreen(
    onOpenInspector: (String) -> Unit
) {
    val viewModel: LibraryViewModel = appViewModel { LibraryViewModel(it) }
    val list = viewModel.listState.collectAsStateWithLifecycle()
    val chrome = viewModel.chromeState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val container = rememberContainer()
    val snackbar = remember { SnackbarHostState() }

    // Dialog targets. Held as explicit state objects (not delegated vars) so
    // the remembered row callbacks below can capture them safely: a captured
    // MutableState is one stable instance for the whole screen.
    val deleteTarget = remember { mutableStateOf<LibraryEntity?>(null) }
    val renameTarget = remember { mutableStateOf<LibraryEntity?>(null) }
    val exportTarget = remember { mutableStateOf<LibraryEntity?>(null) }
    val showFolder = remember { mutableStateOf(false) }
    val confirmBatchDelete = remember { mutableStateOf(false) }
    val confirmBatchRemove = remember { mutableStateOf(false) }

    // Selection mode owns the back gesture: the first back press leaves the
    // multi-selection instead of the screen.
    BackHandler(enabled = chrome.value.selectionMode) { viewModel.clearSelection() }

    // The Android file picker with several files at once. The intent asks
    // for every file (a provider's MIME report cannot be trusted for IPAs;
    // the content decides, never the name) and for a grant that survives
    // reboots, which the reference-based Library needs.
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        val uris = buildList {
            data?.clipData?.let { clip ->
                for (index in 0 until clip.itemCount) add(clip.getItemAt(index).uri)
            } ?: data?.data?.let { add(it) }
        }
        if (uris.isNotEmpty()) viewModel.import(uris)
    }
    val importIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        type = "*/*"
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val target = exportTarget.value
        if (uri != null && target != null) viewModel.export(target.id, uri)
        exportTarget.value = null
    }

    // One message at a time through the snackbar; consumed right after.
    LaunchedEffect(chrome.value.message) {
        chrome.value.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    // The row callbacks: remembered ONCE, taking the item, reading volatile
    // state only at call time. `isSelecting()` is the crucial one — a tap
    // means "toggle" or "open" depending on the selection mode, and reading
    // that inside the callback (instead of capturing it) keeps the callback
    // a single stable instance forever.
    val onRowTap = remember(viewModel, onOpenInspector) {
        { item: LibraryEntity ->
            if (viewModel.isSelecting()) viewModel.toggleSelection(item.id) else onOpenInspector(item.id)
        }
    }
    val onLongPress = remember(viewModel) {
        { item: LibraryEntity -> viewModel.beginSelection(item.id) }
    }
    val onRename = remember(renameTarget) {
        { item: LibraryEntity -> renameTarget.value = item }
    }
    val onDelete = remember(deleteTarget) {
        { item: LibraryEntity -> deleteTarget.value = item }
    }
    val onShare = remember(context, container) {
        { item: LibraryEntity ->
            val uri = container.libraryRepository.shareUri(item)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, item.fileName))
        }
    }
    val onExport = remember(exportLauncher, exportTarget) {
        { item: LibraryEntity ->
            exportTarget.value = item
            exportLauncher.launch(item.fileName)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            ApporaTopBar(
                title = stringResourceCompat(R.string.library_title),
                subtitle = stringResourceCompat(R.string.library_subtitle),
                actions = {
                    // Where finished downloads are saved; the Library shows what
                    // that folder holds, so the location belongs here.
                    IconButton(onClick = { showFolder.value = true }) {
                        Icon(
                            Icons.Outlined.FolderOpen,
                            contentDescription = stringResourceCompat(R.string.settings_download_folder),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { importLauncher.launch(importIntent) }) {
                        if (chrome.value.importing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = stringResourceCompat(R.string.library_import)
                            )
                        }
                    }
                }
            )

            Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                SearchField(
                    value = list.value.query,
                    onValueChange = viewModel::setQuery,
                    hint = stringResourceCompat(R.string.library_search_hint)
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(LibrarySort.entries) { sort ->
                            OutlinedPill(
                                text = when (sort) {
                                    LibrarySort.NAME -> stringResourceCompat(R.string.library_sort_name)
                                    LibrarySort.DATE -> stringResourceCompat(R.string.library_sort_date)
                                    LibrarySort.SIZE -> stringResourceCompat(R.string.library_sort_size)
                                },
                                selected = sort == list.value.sort,
                                onClick = { viewModel.setSort(sort) }
                            )
                        }
                    }
                    OutlinedPill(
                        text = when (list.value.filter) {
                            LibraryFilter.ALL -> stringResourceCompat(R.string.library_filter_all)
                            LibraryFilter.DECRYPTED -> stringResourceCompat(R.string.library_filter_decrypted)
                            LibraryFilter.ENCRYPTED -> stringResourceCompat(R.string.library_filter_encrypted)
                        },
                        selected = list.value.filter != LibraryFilter.ALL,
                        onClick = {
                            viewModel.setFilter(
                                when (list.value.filter) {
                                    LibraryFilter.ALL -> LibraryFilter.DECRYPTED
                                    LibraryFilter.DECRYPTED -> LibraryFilter.ENCRYPTED
                                    LibraryFilter.ENCRYPTED -> LibraryFilter.ALL
                                }
                            )
                        }
                    )
                }
                Spacer(Modifier.height(6.dp))
                // Import progress is chrome: it updates freely without the
                // list ever hearing about it.
                if (chrome.value.importing) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = chrome.value.importProgress
                            ?: stringResourceCompat(R.string.label_loading),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1
                    )
                }
            }

            when {
                // The database has not spoken yet. Showing the empty state
                // here was the flash on every cold open: the list is not
                // empty, it is not loaded. Nothing is rendered for that
                // frame or two — cheaper and calmer than any placeholder.
                !list.value.loaded -> Unit

                list.value.visible.isEmpty() -> EmptyState(
                    icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                    title = stringResourceCompat(R.string.library_empty_title),
                    body = stringResourceCompat(R.string.library_empty_body),
                    actionLabel = stringResourceCompat(R.string.library_import),
                    onAction = { importLauncher.launch(importIntent) }
                )

                else -> {
                    // The list content reads NO chrome state: the padding
                    // is computed here (it only depends on the selection
                    // MODE, which changes once per mode switch) and passed
                    // down as a value, and the rows get the chrome state
                    // object to read their own flag from.
                    val selectionExtra =
                        if (chrome.value.selectionMode) selectionBarListExtra() else 0.dp
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            bottom = bottomListPadding(extra = selectionExtra)
                                .calculateBottomPadding()
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            list.value.visible,
                            key = { it.id },
                            contentType = { "library-item" }
                        ) { item ->
                            LibraryRow(
                                item = item,
                                chrome = chrome,
                                onRowTap = onRowTap,
                                onLongPress = onLongPress,
                                onRename = onRename,
                                onShare = onShare,
                                onExport = onExport,
                                onDelete = onDelete
                            )
                        }
                    }
                }
            }
        }
        SnackbarHost(hostState = snackbar)

        // The multi-selection bar floats over the list, pinned to the bottom,
        // with the two actions a Library selection supports: deleting the
        // selected packages (Appora's own downloads are deleted from
        // storage, imported references keep their files) and removing the
        // entries without touching any file.
        //
        // floatingBarBottomPadding() keeps the bar clear of the pill
        // navigation on this top-level screen (the pill is drawn over
        // anything that ignores its footprint) and imePadding() lifts it
        // above the keyboard whenever system UI claims the bottom edge.
        if (chrome.value.selectionMode && chrome.value.selected.isNotEmpty()) {
            SelectionBar(
                count = chrome.value.selected.size,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .imePadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = floatingBarBottomPadding() + 12.dp),
                actions = {
                    FilledTonalButton(onClick = { confirmBatchRemove.value = true }) {
                        Icon(
                            Icons.Outlined.LinkOff,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = stringResourceCompat(
                                R.string.library_batch_remove,
                                chrome.value.selected.size
                            ),
                            maxLines = 1
                        )
                    }
                    Button(onClick = { confirmBatchDelete.value = true }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = stringResourceCompat(
                                R.string.library_batch_delete,
                                chrome.value.selected.size
                            ),
                            maxLines = 1
                        )
                    }
                }
            )
        }
    }

    if (showFolder.value) {
        ModalBottomSheet(
            onDismissRequest = { showFolder.value = false },
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResourceCompat(R.string.downloads_folder_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = stringResourceCompat(R.string.downloads_folder_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                DownloadFolderSetting(
                    folder = chrome.value.downloadFolder,
                    onPicked = viewModel::pickDownloadFolder,
                    onReset = viewModel::resetDownloadFolder
                )
            }
        }
    }

    deleteTarget.value?.let { item ->
        val referenced = item.source == LibraryRepository.SOURCE_IMPORT
        ConfirmDialog(
            title = stringResourceCompat(R.string.action_delete),
            body = if (referenced) {
                stringResourceCompat(R.string.library_remove_reference_confirm, item.fileName)
            } else {
                stringResourceCompat(R.string.library_delete_confirm, item.fileName)
            },
            confirmLabel = stringResourceCompat(R.string.action_delete),
            onConfirm = {
                viewModel.delete(item.id)
                deleteTarget.value = null
            },
            onDismiss = { deleteTarget.value = null }
        )
    }

    if (confirmBatchDelete.value) {
        val count = chrome.value.selected.size
        ConfirmDialog(
            title = stringResourceCompat(R.string.library_batch_delete_title, count),
            body = stringResourceCompat(R.string.library_batch_delete_confirm),
            confirmLabel = stringResourceCompat(R.string.action_delete),
            onConfirm = {
                viewModel.deleteSelected()
                confirmBatchDelete.value = false
            },
            onDismiss = { confirmBatchDelete.value = false }
        )
    }

    if (confirmBatchRemove.value) {
        val count = chrome.value.selected.size
        ConfirmDialog(
            title = stringResourceCompat(R.string.library_batch_remove_title, count),
            body = stringResourceCompat(R.string.library_batch_remove_confirm),
            confirmLabel = stringResourceCompat(R.string.library_batch_remove),
            onConfirm = {
                viewModel.removeSelected()
                confirmBatchRemove.value = false
            },
            onDismiss = { confirmBatchRemove.value = false }
        )
    }

    renameTarget.value?.let { item ->
        TextInputDialog(
            title = stringResourceCompat(R.string.library_rename_title),
            label = stringResourceCompat(R.string.library_rename_hint),
            initialValue = item.fileName,
            onConfirm = { name ->
                viewModel.rename(item.id, name)
                renameTarget.value = null
            },
            onDismiss = { renameTarget.value = null }
        )
    }
}

/**
 * One Library package. A long-press starts the multi-selection; while it is
 * active a tap toggles the row instead of opening the inspector, and the
 * selected rows carry the same border-and-tint the batch screens use.
 *
 * The row reads its selected flag from the chrome state through
 * [derivedStateOf]: when the selection changes, only the rows whose flag
 * actually flipped recompose — never the whole visible window.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryRow(
    item: LibraryEntity,
    chrome: State<LibraryChromeState>,
    onRowTap: (LibraryEntity) -> Unit,
    onLongPress: (LibraryEntity) -> Unit,
    onRename: (LibraryEntity) -> Unit,
    onShare: (LibraryEntity) -> Unit,
    onExport: (LibraryEntity) -> Unit,
    onDelete: (LibraryEntity) -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val selected by remember(item.id) {
        derivedStateOf { chrome.value.selected.contains(item.id) }
    }
    val selectionBorder = if (selected) {
        Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large)
    } else {
        Modifier
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        modifier = Modifier
            .fillMaxWidth()
            .then(selectionBorder)
            .combinedClickable(
                onClick = { onRowTap(item) },
                onLongClick = { onLongPress(item) }
            )
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIcon(
                // The icon read from the package itself, with the store
                // artwork of the downloaded app as the fallback.
                url = item.artworkUrl,
                name = item.appName.ifBlank { item.fileName },
                size = 44.dp,
                corner = 11.dp,
                ipaLocation = item.filePath
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
            ) {
                Text(
                    text = item.appName.ifBlank { item.fileName },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                val details = buildList {
                    if (item.version.isNotBlank()) add("v${item.version}")
                    if (item.minOs.isNotBlank()) add("iOS ${item.minOs}+")
                }
                Text(
                    text = details.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = formatDate(item.downloadedAt ?: item.importedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // The trailing information block: the DRM state pill directly
            // above the real file size, both aligned to the right edge of
            // the card. A package whose state could not be read shows the
            // size alone — never a guessed pill.
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.padding(start = 8.dp)
            ) {
                item.encrypted?.let { encrypted ->
                    EncryptionBadge(encrypted = encrypted)
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    text = formatFileSize(item.sizeBytes),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    maxLines = 1
                )
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = null)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResourceCompat(R.string.library_inspect)) },
                        onClick = { menu = false; onRowTap(item) }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResourceCompat(R.string.action_rename)) },
                        onClick = { menu = false; onRename(item) }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResourceCompat(R.string.action_share)) },
                        onClick = { menu = false; onShare(item) }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResourceCompat(R.string.action_export)) },
                        onClick = { menu = false; onExport(item) }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResourceCompat(R.string.action_delete),
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = { menu = false; onDelete(item) }
                    )
                }
            }
        }
    }
}

/**
 * FairPlay DRM state of one package, read from its executable's
 * LC_ENCRYPTION_INFO command: encrypted App Store package or decrypted
 * build. The color pair matches the inspection screen's chips.
 */
@Composable
private fun EncryptionBadge(encrypted: Boolean) {
    val color = if (encrypted) Warning else Success
    Surface(
        color = color.copy(alpha = 0.14f),
        contentColor = color,
        shape = RoundedCornerShape(50)
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            text = stringResourceCompat(
                if (encrypted) R.string.library_status_encrypted else R.string.library_status_decrypted
            ),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1
        )
    }
}
