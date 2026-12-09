package com.appora.app.di

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Settings
import androidx.work.WorkManager
import com.appora.app.data.db.ApporaDatabase
import com.appora.app.data.downloads.DownloadStorage
import com.appora.app.data.downloads.LibraryFolderWatcher
import com.appora.app.data.downloads.watchPaths
import com.appora.app.data.engine.IpatoolEngine
import com.appora.app.data.engine.ItunesApi
import com.appora.app.data.ipa.IpaIconStore
import com.appora.app.data.repo.AccountRepository
import com.appora.app.data.repo.ActivityRepository
import com.appora.app.data.repo.AppRepository
import com.appora.app.data.repo.DownloadRepository
import com.appora.app.data.repo.LibraryRepository
import com.appora.app.data.repo.PurchaseRepository
import com.appora.app.data.repo.SettingsRepository
import com.appora.app.data.security.KeystorePassphraseStore
import com.appora.app.data.work.AcquireQueue
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Manual dependency container. Appora deliberately avoids a DI framework so the
 * engine, database, and repositories are easy to audit and test.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val context: Context get() = appContext

    val database: ApporaDatabase = ApporaDatabase.build(appContext)
    val engine: IpatoolEngine = IpatoolEngine(appContext)
    val itunes: ItunesApi = ItunesApi()
    val vault: KeystorePassphraseStore = KeystorePassphraseStore(appContext)
    val settingsRepository: SettingsRepository = SettingsRepository(appContext)

    /**
     * One engine run per Apple Account at a time: every state-changing engine
     * call (a license purchase, a package download) works on the account's
     * shared session state, and two of them at once can corrupt that state or
     * trip Apple's per-account rate limiting — the exact class of failure a
     * batch download invites. Metadata (search, details, versions) stays
     * parallel; it only reads.
     */
    private val engineLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    fun engineLock(accountId: String): Mutex = engineLocks.getOrPut(accountId) { Mutex() }

    /** Reads and writes the folder packages are saved to (device Downloads or a user-picked folder). */
    val downloadStorage: DownloadStorage = DownloadStorage(appContext)

    /** Extracted app icons of the packages in the Library. */
    val iconStore: IpaIconStore = IpaIconStore(appContext)

    val accountRepository: AccountRepository = AccountRepository(
        context = appContext,
        accountDao = database.accountDao(),
        activityDao = database.activityDao(),
        engine = engine,
        vault = vault
    )

    val appRepository: AppRepository = AppRepository(
        appDao = database.appDao(),
        accountDao = database.accountDao(),
        purchaseDao = database.purchaseDao(),
        versionDao = database.versionDao(),
        activityDao = database.activityDao(),
        engine = engine,
        itunes = itunes,
        accountRepository = accountRepository,
        settingsRepository = settingsRepository,
        engineLockFor = ::engineLock
    )

    val purchaseRepository: PurchaseRepository = PurchaseRepository(
        purchaseDao = database.purchaseDao(),
        accountDao = database.accountDao(),
        accountRepository = accountRepository,
        engine = engine,
        itunes = itunes,
        activityDao = database.activityDao()
    )

    val downloadRepository: DownloadRepository = DownloadRepository(
        context = appContext,
        downloadDao = database.downloadDao(),
        accountDao = database.accountDao(),
        settingsRepository = settingsRepository,
        storage = downloadStorage
    )

    val libraryRepository: LibraryRepository = LibraryRepository(
        context = appContext,
        libraryDao = database.libraryDao(),
        activityDao = database.activityDao(),
        settingsRepository = settingsRepository,
        downloadStorage = downloadStorage
    )

    /** The durable background acquisition queue; drained by AcquireWorker. */
    val acquireQueue: AcquireQueue = AcquireQueue(
        context = appContext,
        operationDao = database.operationDao(),
        settingsRepository = settingsRepository
    )

    val activityRepository: ActivityRepository = ActivityRepository(database.activityDao())

    private val containerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Reacts to file changes in the download folder while the app is open (see [LibraryFolderWatcher]). */
    private val folderWatcher = LibraryFolderWatcher(containerScope) {
        // Forced: a file event just happened, so the folder must be read
        // again even when another sync ran moments ago.
        libraryRepository.syncWithDownloadFolder(force = true)
    }

    init {
        // Housekeeping: drop engine state directories left behind by interrupted
        // sign-ins, and publish the proxy setting to the engine process.
        containerScope.launch {
            runCatching { accountRepository.pruneOrphanStateDirs() }
        }
        // The default download folder (Download/Appora) is created on first
        // run — and quietly verified on every later start, so a user who
        // deleted it gets it back before the next download needs it. A user
        // who picked their own folder keeps that folder: this only ever
        // touches the default location.
        containerScope.launch {
            runCatching { downloadStorage.ensureDefaultFolder() }
        }
        // Start-up recovery, in this order:
        // 1. Downloads left QUEUED/RUNNING by a process death get their worker
        //    back, so the queue never shows eternally-frozen 0% rows.
        // 2. Packages earlier versions saved privately are added to the
        //    Library, rows saved before sizes were stored get their size, and
        //    the download folder is scanned so every package on disk is in
        //    the Library.
        // 3. Acquisitions that were running when the process died go back in
        //    line, and the queue worker is scheduled for what is waiting.
        containerScope.launch {
            runCatching { downloadRepository.reconcileOrphans() }
            runCatching { libraryRepository.adoptPrivateDownloads() }
            runCatching { libraryRepository.refreshMissingSizes() }
            runCatching { libraryRepository.syncWithDownloadFolder(force = true) }
            runCatching {
                database.operationDao().requeueInterruptedAcquires(System.currentTimeMillis())
                acquireQueue.scheduleIfPending()
            }
        }
        // Packages whose icon could not be extracted earlier (a crushed PNG
        // before the repair, a busy provider) get another chance once per app
        // start.
        containerScope.launch {
            runCatching { iconStore.resetFailures() }
        }
        // A new download folder means the Library has to learn what is in
        // it; the scan also drops entries of files that vanished. The same
        // settings also (re)arm the folder watcher: it observes the folder
        // itself while the app is open, so files added, deleted or moved by
        // anything land in the Library without a manual refresh.
        containerScope.launch {
            settingsRepository.settings
                .map { it.downloadFolderUri to it.downloadSubfolder }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    runCatching { libraryRepository.syncWithDownloadFolder(force = true) }
                    runCatching { folderWatcher.watch(downloadStorage.watchPaths(settingsRepository.current())) }
                }
        }
        containerScope.launch {
            settingsRepository.settings
                .map { downloadStorage.watchPaths(it) }
                .distinctUntilChanged()
                .collect { paths -> folderWatcher.watch(paths) }
        }
        // WorkManager keeps the network rule a download request was created
        // with, so a change of the mobile-data setting only reaches waiting
        // downloads when their requests are replaced. The first value is the
        // stored setting, so it is not a change.
        containerScope.launch {
            settingsRepository.settings
                .map { it.mobileData }
                .distinctUntilChanged()
                .drop(1)
                .collect { runCatching { downloadRepository.refreshConstraints() } }
        }
        // The owned/Acquired badge, the OWNED filter and the Download gate all
        // derive from the local purchase history, so that history has to be
        // Apple's. Every active-account change (app start, first sign-in,
        // switching between multiple accounts) re-syncs the history in the
        // background if it is missing or older than six hours; a fresh history
        // costs nothing more than two tiny DB queries.
        containerScope.launch {
            accountRepository.activeAccount.collect { account ->
                if (account != null) {
                    runCatching { purchaseRepository.syncIfStale(account.id) }
                }
            }
        }
    }

    fun clearEngineCache() {
        File(appContext.cacheDir, "engine").deleteRecursively()
        File(appContext.cacheDir, "engine-probe").deleteRecursively()
    }

    // ---- Concurrent download limiter -------------------------------------
    // Each download runs a full engine child process (~100 MB RSS). Without a
    // cap, queueing a batch spawned every download at once, risking OOM kills
    // and Apple rate limits. This makes Settings → Simultaneous downloads
    // actually mean something.

    private val gateMutex = Mutex()
    private var activeEngineDownloads = 0

    /**
     * Runs [block] once fewer than [limit] engine downloads are in flight.
     * The limit is re-read per worker from settings, so the slider takes
     * effect for the next download without restarting anything.
     */
    suspend fun <T> withDownloadSlot(limit: Int, block: suspend () -> T): T {
        val cap = limit.coerceIn(1, 5)
        while (true) {
            val acquired = gateMutex.withLock {
                if (activeEngineDownloads < cap) {
                    activeEngineDownloads++
                    true
                } else {
                    false
                }
            }
            if (acquired) {
                try {
                    return block()
                } finally {
                    gateMutex.withLock { activeEngineDownloads-- }
                }
            }
            delay(300)
        }
    }

    /** Removes every trace of the account: engine state, packages, icons, the database and the settings. */
    suspend fun wipeAll() {
        runCatching { WorkManager.getInstance(appContext).cancelAllWork() }
        // Give up the grant for a user-picked download folder before the
        // setting that names it is cleared.
        runCatching { downloadStorage.releaseFolder(settingsRepository.current()) }
        File(appContext.cacheDir, "engine").deleteRecursively()
        File(appContext.cacheDir, "engine-probe").deleteRecursively()
        File(appContext.cacheDir, "ipa-icons").deleteRecursively()
        File(appContext.filesDir, "engine").deleteRecursively()
        File(appContext.filesDir, "downloads").deleteRecursively()
        File(appContext.filesDir, "library").deleteRecursively()
        File(appContext.filesDir, "staging").deleteRecursively()
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { database.clearAllTables() }
        }
        accountRepository.wipeAll()
        settingsRepository.clearAll()
    }
}
