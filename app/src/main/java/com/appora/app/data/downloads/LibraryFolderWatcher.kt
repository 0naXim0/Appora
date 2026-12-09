package com.appora.app.data.downloads

import android.os.Environment
import android.os.FileObserver
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.repo.AppSettings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the Library in step with the download folder while Appora is open.
 *
 * Every change Android reports for the watched folders — a file another app
 * saved there, a download that finished, a file the user deleted or moved —
 * is debounced and then answered with one folder sync. The sync itself is
 * incremental and cheap (a folder listing plus a database comparison; the
 * metadata of a package is only read when its row is new), so reacting to
 * every event costs nothing noticeable, and nobody ever has to refresh the
 * Library by hand.
 *
 * Folders behind a document provider that hides its real path cannot be
 * watched with [FileObserver]; the Library's scan on open and the
 * download-finished hook cover those, and this class simply has nothing
 * to observe for them.
 */
class LibraryFolderWatcher(
    private val scope: CoroutineScope,
    private val onFolderChanged: suspend () -> Unit
) {

    private var observers: List<FileObserver> = emptyList()

    private val armMutex = Mutex()
    private var pendingSync: Job? = null

    /**
     * Starts watching [paths]; everything watched before is given up. An
     * empty list (nothing observable) leaves the watcher idle.
     */
    fun watch(paths: List<String>) {
        observers.forEach { it.stopWatching() }
        observers = paths.filter { it.isNotBlank() }.map { path ->
            observerFor(path).also { it.startWatching() }
        }
        if (observers.isNotEmpty()) {
            ApporaLog.d("LIBRARY", "watching ${observers.size} folder(s) for package changes")
        }
    }

    fun stop() {
        observers.forEach { it.stopWatching() }
        observers = emptyList()
        pendingSync?.cancel()
    }

    /** One observer over one directory: every relevant event schedules one debounced sync. */
    private fun observerFor(path: String): FileObserver =
        object : FileObserver(File(path), EVENTS) {
            override fun onEvent(event: Int, fileName: String?) {
                if (event and EVENTS != 0) scheduleSync()
            }
        }

    /**
     * Many events arrive in bursts (a browser writes and renames into place,
     * a file manager moves a set of files), and a sync only makes sense after
     * things have settled: the previous timer is cancelled and a new one
     * starts, so the folder is read once per burst, not once per event.
     */
    private fun scheduleSync() {
        scope.launch {
            armMutex.withLock {
                pendingSync?.cancel()
                pendingSync = launch {
                    delay(DEBOUNCE_MS)
                    runCatching { onFolderChanged() }
                        .onFailure { ApporaLog.d("LIBRARY", "watched-folder sync failed: ${it.message}") }
                }
            }
        }
    }

    companion object {
        /**
         * Files being created, finished, deleted or moved. CLOSE_WRITE is
         * what a finished download or a browser's in-place write sends.
         */
        private const val EVENTS =
            FileObserver.CREATE or
                FileObserver.DELETE or
                FileObserver.MOVED_TO or
                FileObserver.MOVED_FROM or
                FileObserver.CLOSE_WRITE

        private const val DEBOUNCE_MS = 1_500L
    }
}

/** The folders worth watching for [settings]: real file paths only. */
fun DownloadStorage.watchPaths(settings: AppSettings): List<String> = when (val target = target(settings)) {
    is DownloadTarget.PublicDownloads -> {
        // The Download root reports its direct children (where versions
        // before the Appora folder saved their packages), the Appora
        // folder the packages inside it.
        val root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
        if (target.subfolder) listOf(root, "$root/Appora") else listOf(root)
    }

    is DownloadTarget.PickedFolder ->
        // A provider that keeps its real path to itself cannot be watched;
        // the Library's own scan on open covers it.
        listOfNotNull(folderPath(target.treeUri))
}
