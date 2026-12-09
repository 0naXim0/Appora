package com.appora.app.data.engine

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.layout.size
import androidx.datastore.preferences.core.edit
import com.appora.app.data.debug.ApporaLog
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import com.appora.app.ui.theme.Success
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Talks to the bundled App Store engine (`libappora-engine.so`, a PIE build of
 * ipatool-termux) over its JSON CLI.
 *
 * Security notes:
 * - The Apple ID password is written to the child's stdin, never to argv.
 * - The keychain passphrase is passed through the process environment, never argv.
 * - Each account gets an isolated HOME/XDG state directory, which also holds the
 *   engine's persisted device identity (a locally administered unicast MAC stored
 *   in machine-id), so the guid is stable across sessions without reading the
 *   Android network interfaces (netlinkrib is denied to apps on Android 11+).
 * - No credential is logged. Engine stdout/stderr are kept only in memory for the
 *   current call and reduced to structured results.
 */
class IpatoolEngine(private val context: Context) {

    /** Optional HTTP(S) proxy, applied through the child process environment. */
    @Volatile
    var proxy: String = ""

    /**
     * Persistent engine cache (SAP Apple components, Unicorn runtime). Kept
     * under filesDir, not cacheDir, so Android can never purge the ~130 MB of
     * one-time Apple components and force a multi-gigabyte re-bootstrap.
     */
    val engineCacheDir: File
        get() = File(context.filesDir, "engine/cache")

    init {
        migrateLegacyCache()
    }

    /**
     * Moves any engine cache left by earlier Appora builds (which pointed XDG_CACHE_HOME
     * at the OS-managed cacheDir) into the persistent location, then removes
     * the legacy directory.
     */
    private fun migrateLegacyCache() {
        val legacy = File(context.cacheDir, "engine")
        if (!legacy.exists()) return
        runCatching {
            if (legacy.resolve("ipatool/sap").isDirectory && !sapAssetsReady()) {
                File(engineCacheDir, "ipatool").let { target ->
                    target.parentFile?.mkdirs()
                    legacy.resolve("ipatool").copyRecursively(target, overwrite = true)
                }
            }
        }
        runCatching { legacy.deleteRecursively() }
    }

    /**
     * True when the engine's pinned Apple frameworks (SAP store-emulation
     * assets) are already cached, i.e. sign-in will NOT trigger the one-time
     * bootstrap that streams Apple's macOS restore image from the CDN.
     *
     * Engine 1.3 pins the v5 bundle (macOS 27.0.1 / 26A434 profile): seven
     * framework files including the FairPlay components. A legacy v4 cache
     * does not satisfy the check, so the engine re-bootstraps once.
     */
    fun sapAssetsReady(): Boolean {
        val sapRoot = File(engineCacheDir, "ipatool/sap")
        val directories = sapRoot.listFiles { file -> file.isDirectory } ?: return false
        return directories.any { directory ->
            SAP_ASSET_FILES.all { name -> File(directory, name).length() > 0L }
        }
    }
    val binary: File
        get() = File(context.applicationInfo.nativeLibraryDir, ENGINE_SONAME)

    fun isSupported(): Boolean = Build.SUPPORTED_ABIS.contains("arm64-v8a")

    fun isAvailable(): Boolean = isSupported() && binary.exists() && binary.canExecute()

    suspend fun version(): String = withContext(Dispatchers.IO) {
        val result = execute(
            stateDir = context.cacheDir.resolve("engine-probe"),
            passphrase = "",
            args = listOf("--version"),
            jsonMode = false,
            timeoutMs = 15_000
        )
        result.stdout.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.contains("version", ignoreCase = true) }
            ?: "appora"
    }

    suspend fun diagnose(): EngineDiagnostic = withContext(Dispatchers.IO) {
        val stateRoot = context.filesDir.resolve("engine/accounts")
        val cacheRoot = engineCacheDir
        EngineDiagnostic(
            binaryExists = binary.exists(),
            binaryExecutable = binary.canExecute(),
            supportedAbi = isSupported(),
            version = runCatching { version() }.getOrDefault("unavailable"),
            path = binary.absolutePath,
            stateDirectories = stateRoot.listFiles()?.count { it.isDirectory } ?: 0,
            cacheBytes = directorySize(cacheRoot)
        )
    }

    suspend fun accountInfo(stateDir: File, passphrase: String): EngineAccountInfo {
        val result = execute(stateDir, passphrase, listOf("auth", "info"))
        val error = result.errorObject()
        if (error != null) throw ApporaException.fromEngine(error.errorText())
        val obj = result.successObject() ?: result.lastObject()
            ?: throw ApporaException(ErrorKind.AUTH, "Apple session not found")
        return EngineAccountInfo(
            email = obj.str("email").orEmpty(),
            name = obj.str("name").orEmpty(),
            storefront = obj.str("storefront").orEmpty()
        )
    }

    /**
     * Size of the last component bootstrap that finished on this device, in
     * bytes the engine read. 0 until one completed, because the engine does
     * not announce the size in advance: it is what lets the next bootstrap
     * show a real percentage instead of a bare byte counter.
     */
    fun lastBootstrapBytes(): Long =
        context.getSharedPreferences(ENGINE_PREFS, Context.MODE_PRIVATE)
            .getLong(BOOTSTRAP_BYTES, 0L)

    private fun recordBootstrap(bytes: Long) {
        if (bytes <= 0L) return
        context.getSharedPreferences(ENGINE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(BOOTSTRAP_BYTES, bytes)
            .apply()
    }

    /**
     * Signs in to Apple. [onProgress] receives the engine's setup stages as
     * they happen (see [SetupProgress]); it is called from a reader thread
     * while the call is running.
     *
     * The call is bounded two ways: a total limit, which the engine gets
     * extended when it starts a one-time component download, and an idle
     * limit, so a connection that went silent fails with a message instead
     * of leaving a progress indicator on screen indefinitely. Cancelling the
     * coroutine stops the engine process.
     */
    suspend fun login(
        stateDir: File,
        passphrase: String,
        email: String,
        password: String,
        authCode: String?,
        onProgress: (SetupProgress) -> Unit = {}
    ): EngineAuthResult {
        val args = mutableListOf("auth", "login", "-e", email, "--password-stdin")
        if (!authCode.isNullOrBlank()) args.addAll(listOf("--auth-code", authCode.trim()))

        // Written from the engine's stderr reader, read after the call.
        val bootstrapStarted = java.util.concurrent.atomic.AtomicBoolean(false)
        val bootstrapBytes = java.util.concurrent.atomic.AtomicLong(0L)

        val result = execute(
            stateDir = stateDir,
            passphrase = passphrase,
            args = args,
            stdin = password + "\n",
            timeoutMs = AUTH_TIMEOUT_MS,
            idleTimeoutMs = AUTH_IDLE_TIMEOUT_MS,
            onStderr = { line ->
                val progress = parseSetupLine(line) ?: return@execute
                if (progress.stage == SetupStage.FETCHING_COMPONENTS) {
                    bootstrapStarted.set(true)
                    bootstrapBytes.updateAndGet { maxOf(it, progress.transferredBytes) }
                }
                onProgress(progress)
            },
            extendDeadlineBy = { line ->
                // The engine decides what it needs: it can start a bootstrap
                // even when the cached components looked ready to Appora
                // (for example after it pinned a newer bundle). From that
                // moment the call gets the long bound.
                if (line == "APPORA_STATUS sap=bootstrap" || line == "APPORA_STATUS unicorn=bootstrap") {
                    SAP_BOOTSTRAP_TIMEOUT_MS
                } else {
                    null
                }
            }
        )
        // The size is recorded only when Apple accepted the credentials: an
        // aborted bootstrap would store a partial count as the expected size.
        val recordBootstrapIfCompleted = {
            if (bootstrapStarted.get()) recordBootstrap(bootstrapBytes.get())
        }

        val objects = result.objects()
        val twoFactor = objects.any {
            it.str("message")?.contains("2FA code is required", ignoreCase = true) == true ||
                it.errorText().contains("2FA code is required", ignoreCase = true)
        }
        if (twoFactor) {
            recordBootstrapIfCompleted()
            return EngineAuthResult.NeedsTwoFactor
        }

        val success = result.successObject()
        if (success != null) {
            recordBootstrapIfCompleted()
            return EngineAuthResult.Success(
                email = success.str("email")?.takeIf { it.isNotBlank() } ?: email,
                name = success.str("name").orEmpty(),
                storefront = success.str("storefront").orEmpty()
            )
        }

        val error = result.errorObject()
            ?: result.lastObject()
            ?: return EngineAuthResult.Failure(
                ApporaException(ErrorKind.UNKNOWN, result.stderr.take(800).ifBlank { "Apple sign-in failed" })
            )
        return EngineAuthResult.Failure(ApporaException.fromEngine(error.errorText()))
    }

    suspend fun revoke(stateDir: File, passphrase: String) {
        val result = execute(stateDir, passphrase, listOf("auth", "revoke"))
        val error = result.errorObject() ?: return
        val text = error.errorText()
        // Revoking an already-empty keychain is not a user-visible failure.
        if (text.contains("could not be found", ignoreCase = true) ||
            text.contains("not found", ignoreCase = true)
        ) {
            return
        }
        throw ApporaException.fromEngine(text)
    }

    suspend fun search(
        stateDir: File,
        passphrase: String,
        term: String,
        limit: Int,
        platform: String?
    ): List<EngineApp> {
        val args = mutableListOf("search", term, "-l", limit.toString())
        if (!platform.isNullOrBlank()) args.addAll(listOf("--platform", platform))
        val result = execute(stateDir, passphrase, args)
        val error = result.errorObject()
        if (error != null) throw ApporaException.fromEngine(error.errorText())
        val obj = result.objects().firstOrNull { it["apps"] is JsonArray || it["results"] is JsonArray }
            ?: result.successObject()
            ?: return emptyList()
        val array = (obj["apps"] as? JsonArray) ?: (obj["results"] as? JsonArray) ?: return emptyList()
        return array.mapNotNull { element -> parseEngineApp(element) }
    }

    suspend fun purchase(
        stateDir: File,
        passphrase: String,
        appId: Long,
        platform: String?
    ): Pair<Boolean, Boolean> {
        val args = mutableListOf("purchase", "-i", appId.toString())
        if (!platform.isNullOrBlank()) args.addAll(listOf("--platform", platform))
        val result = execute(stateDir, passphrase, args, timeoutMs = ACQUIRE_TIMEOUT_MS)
        val error = result.errorObject()
        if (error != null) throw ApporaException.fromEngine(error.errorText())
        val obj = result.successObject() ?: result.lastObject()
            ?: throw ApporaException(ErrorKind.UNKNOWN, "Apple did not confirm the acquisition")
        val alreadyOwned = obj["alreadyOwned"]?.jsonPrimitive?.booleanOrNull == true
        return true to alreadyOwned
    }

    suspend fun listVersions(
        stateDir: File,
        passphrase: String,
        appId: Long,
        platform: String?
    ): Pair<List<String>, String?> {
        val args = mutableListOf("list-versions", "-i", appId.toString())
        if (!platform.isNullOrBlank()) args.addAll(listOf("--platform", platform))
        val result = execute(stateDir, passphrase, args, timeoutMs = METADATA_TIMEOUT_MS)
        val error = result.errorObject()
        if (error != null) throw ApporaException.fromEngine(error.errorText())
        val obj = result.objects().firstOrNull { it["externalVersionIdentifiers"] is JsonArray }
            ?: result.successObject()
            ?: return emptyList<String>() to null
        val ids = (obj["externalVersionIdentifiers"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: emptyList()
        return ids to obj.str("latestExternalVersionID")
    }

    suspend fun versionMetadata(
        stateDir: File,
        passphrase: String,
        appId: Long,
        versionId: String,
        platform: String?
    ): EngineVersion {
        val args = mutableListOf(
            "get-version-metadata",
            "-i", appId.toString(),
            "--external-version-id", versionId
        )
        if (!platform.isNullOrBlank()) args.addAll(listOf("--platform", platform))
        val result = execute(stateDir, passphrase, args, timeoutMs = METADATA_TIMEOUT_MS)
        val error = result.errorObject()
        if (error != null) throw ApporaException.fromEngine(error.errorText())
        val obj = result.successObject() ?: result.lastObject()
            ?: throw ApporaException(ErrorKind.VERSION_UNAVAILABLE, "No metadata returned")
        return EngineVersion(
            versionId = obj.str("externalVersionID") ?: versionId,
            version = obj.str("displayVersion").orEmpty(),
            releaseDate = obj.str("releaseDate"),
            minimumOs = obj.str("minimumOSVersion")?.takeIf { it.isNotBlank() && it != "<nil>" },
            platform = obj.str("platform")
        )
    }

    suspend fun download(
        stateDir: File,
        passphrase: String,
        appId: Long,
        output: File,
        versionId: String?,
        platform: String?,
        purchase: Boolean,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): EngineDownloadResult {
        val args = mutableListOf("download", "-i", appId.toString(), "-o", output.absolutePath)
        if (!versionId.isNullOrBlank()) args.addAll(listOf("--external-version-id", versionId))
        if (!platform.isNullOrBlank()) args.addAll(listOf("--platform", platform))
        if (purchase) args.add("--purchase")

        val tracker = DownloadProgressTracker(output)
        return coroutineScope {
            // The engine stages the package next to the output path (see
            // DownloadProgressTracker), so progress comes from the staging
            // files and the engine's APPORA_PROGRESS lines, never from the
            // final output file, which stays empty until the very end.
            val poller = launch {
                while (isActive) {
                    delay(PROGRESS_POLL_MS)
                    val snapshot = tracker.snapshot()
                    if (snapshot.downloaded > 0) onProgress(snapshot.downloaded, snapshot.total)
                }
            }
            try {
                val result = execute(
                    stateDir = stateDir,
                    passphrase = passphrase,
                    args = args,
                    timeoutMs = DOWNLOAD_TIMEOUT_MS,
                    onStderr = tracker::onStderrLine
                )

                val error = result.errorObject()
                if (error != null) throw ApporaException.fromEngine(error.errorText())
                val obj = result.successObject()
                    ?: throw ApporaException(ErrorKind.ENGINE, "Download did not complete")
                val path = obj.str("output")?.takeIf { it.isNotBlank() } ?: output.absolutePath
                val file = File(path)
                if (!file.exists() || file.length() == 0L) {
                    throw ApporaException(ErrorKind.CORRUPT, "Downloaded file is missing or empty")
                }
                val total = tracker.snapshot().total.takeIf { it > 0 } ?: file.length()
                // The last poll can run before the engine renamed the staging
                // file, so report the finished state explicitly.
                onProgress(file.length(), file.length())
                EngineDownloadResult(
                    outputPath = path,
                    purchased = obj["purchased"]?.jsonPrimitive?.booleanOrNull == true,
                    totalBytes = total
                )
            } finally {
                poller.cancel()
            }
        }
    }

    suspend fun listPurchases(
        stateDir: File,
        passphrase: String,
        page: Int,
        limit: Int,
        platform: String?
    ): EnginePurchasesPage {
        val args = mutableListOf("list-purchases", "-l", limit.toString(), "-p", page.toString())
        if (!platform.isNullOrBlank()) args.addAll(listOf("--platform", platform))
        val result = execute(stateDir, passphrase, args, timeoutMs = METADATA_TIMEOUT_MS)
        val error = result.errorObject()
        if (error != null) throw ApporaException.fromEngine(error.errorText())
        val obj = result.objects().firstOrNull { it["apps"] is JsonArray || it["results"] is JsonArray }
            ?: result.successObject()
            ?: return EnginePurchasesPage(emptyList(), 0, page)
        val array = (obj["apps"] as? JsonArray) ?: (obj["results"] as? JsonArray)
        val apps = array?.mapNotNull { element -> parseEngineApp(element) } ?: emptyList()
        return EnginePurchasesPage(
            apps = apps,
            totalCount = obj.long("totalCount")?.toInt()
                ?: obj.long("total_count")?.toInt()
                ?: obj.long("count")?.toInt()
                ?: apps.size,
            page = obj.long("page")?.toInt() ?: page
        )
    }

    /** Runs several metadata lookups with bounded concurrency, preserving order. */
    suspend fun versionMetadataBatch(
        stateDir: File,
        passphrase: String,
        appId: Long,
        versionIds: List<String>,
        platform: String?,
        parallelism: Int,
        onProgress: (Int, Int) -> Unit
    ): List<Result<EngineVersion>> = coroutineScope {
        val semaphore = Semaphore(parallelism.coerceIn(1, 12))
        val results = arrayOfNulls<Result<EngineVersion>>(versionIds.size)
        var completed = 0
        versionIds.mapIndexed { index, id ->
            launch {
                semaphore.withPermit {
                    results[index] = runCatching {
                        versionMetadata(stateDir, passphrase, appId, id, platform)
                    }
                    completed++
                    onProgress(completed, versionIds.size)
                }
            }
        }.forEach { it.join() }
        results.map { it ?: Result.failure(ApporaException(ErrorKind.UNKNOWN, "Metadata unavailable")) }
    }

    /**
     * Runs one engine command and returns its output.
     *
     * [timeoutMs] bounds the whole call. [idleTimeoutMs] (0 = none) fails the
     * call when the engine printed nothing for that long, which is how a
     * connection that went silent ends instead of a call that waits for its
     * total limit. [extendDeadlineBy] sees every stderr line and may return a
     * new total limit in milliseconds that starts from that moment.
     *
     * Cancelling the caller stops the engine process promptly: the wait is
     * polled in short slices and checks for cancellation on every slice.
     */
    private suspend fun execute(
        stateDir: File,
        passphrase: String,
        args: List<String>,
        stdin: String? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        jsonMode: Boolean = true,
        idleTimeoutMs: Long = 0L,
        onStderr: ((String) -> Unit)? = null,
        extendDeadlineBy: ((String) -> Long?)? = null
    ): ProcessResult = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val callLabel = args.firstOrNull() ?: "--version"
        if (!binary.exists()) {
            ApporaLog.e("ENGINE", "engine binary missing at ${binary.absolutePath}")
            throw ApporaException(ErrorKind.ENGINE, "App Store engine is not installed")
        }
        if (!binary.canExecute()) {
            ApporaLog.e("ENGINE", "engine binary not executable at ${binary.absolutePath}")
            throw ApporaException(ErrorKind.ENGINE, "App Store engine is not executable")
        }
        stateDir.mkdirs()
        File(stateDir, "state").mkdirs()
        File(stateDir, "data").mkdirs()

        ApporaLog.d(
            "ENGINE",
            "exec $callLabel · state=${stateDir.name} · timeout=${timeoutMs / 1000}s"
        )

        val command = mutableListOf(binary.absolutePath)
        if (jsonMode) command.addAll(listOf("--format", "json", "--non-interactive"))
        command.addAll(args)

        val builder = ProcessBuilder(command)
        builder.directory(stateDir)
        builder.redirectErrorStream(false)
        builder.environment().apply {
            clear()
            putAll(baseEnvironment(stateDir, passphrase))
        }

        val process = try {
            builder.start()
        } catch (error: Exception) {
            ApporaLog.e("ENGINE", "exec $callLabel failed to spawn", error)
            // Spawning the engine can fail for reasons outside Appora's control
            // (exec policy, storage, fork limits); surface a categorized error
            // instead of an unhandled IOException.
            throw ApporaException(
                ErrorKind.ENGINE,
                "Could not start the App Store engine",
                error.message
            )
        }

        val stdout = StringBuilder()
        val stderr = StringBuilder()
        var completed = false
        val watchdog = launch {
            try {
                awaitCancellation()
            } finally {
                if (!completed) {
                    runCatching { process.destroyForcibly() }
                }
            }
        }

        try {
            // Feed the password (if any) and close stdin so the child never
            // waits. A child that dies before stdin is written (bad exec,
            // linker error) closes the pipe and the write throws; that is not
            // this call's failure — the exit code and captured output below
            // carry the real reason, so the write is best-effort.
            try {
                process.outputStream.use { stream ->
                    if (!stdin.isNullOrEmpty()) {
                        stream.write(stdin.toByteArray(Charsets.UTF_8))
                    }
                    stream.flush()
                }
            } catch (error: IOException) {
                ApporaLog.d("ENGINE", "stdin closed early for $callLabel: ${error.message}")
            }

            // Reader jobs live in a scope that can never crash the app: they
            // are launched standalone, so an unhandled exception would go to
            // the thread's uncaught handler and kill the process. Draining is
            // wrapped so a stream closed mid-read is the expected end of the
            // stream, not a crash. (InterruptedIOException handling for the
            // "read interrupted by close() on another thread" class of fatal
            // crashes: every cancelled search, timed-out call or fast
            // back-navigation destroyed the process while these readers were
            // still blocked in readLine().)
            val scope = CoroutineScope(
                SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> }
            )
            // The deadline and the last-output time are written by the stderr
            // reader and read by the wait loop below, on other threads.
            val deadline = AtomicLong(SystemClock.elapsedRealtime() + timeoutMs)
            val lastOutputAt = AtomicLong(SystemClock.elapsedRealtime())
            val onLine: (String) -> Unit = { line ->
                lastOutputAt.set(SystemClock.elapsedRealtime())
                if (extendDeadlineBy != null) {
                    extendDeadlineBy(line)?.let { extension ->
                        deadline.updateAndGet { current ->
                            maxOf(current, SystemClock.elapsedRealtime() + extension)
                        }
                    }
                }
                onStderr?.invoke(line)
            }
            val outJob = scope.launch { drain(process.inputStream, stdout, null) }
            val errJob = scope.launch { drain(process.errorStream, stderr, onLine) }

            // Waiting in short slices keeps the call cancellable: a cancelled
            // caller (the user backed out, a screen was left) stops the engine
            // here instead of leaving a child process running until it ends
            // on its own.
            var failure: ApporaException? = null
            while (true) {
                if (process.waitFor(WAIT_SLICE_MS, TimeUnit.MILLISECONDS)) break
                coroutineContext.ensureActive()
                val now = SystemClock.elapsedRealtime()
                failure = when {
                    now >= deadline.get() ->
                        ApporaException(ErrorKind.NETWORK, "Apple did not respond in time")

                    idleTimeoutMs > 0L && now - lastOutputAt.get() >= idleTimeoutMs ->
                        ApporaException(ErrorKind.NETWORK, "Apple stopped responding")

                    else -> null
                }
                if (failure != null) break
            }

            if (failure != null) {
                process.destroyForcibly()
                process.waitFor(3, TimeUnit.SECONDS)
                joinReader(outJob, callLabel)
                joinReader(errJob, callLabel)
                ApporaLog.e(
                    "ENGINE",
                    "exec $callLabel failed after ${(System.currentTimeMillis() - startedAt) / 1000}s: ${failure.message}"
                )
                throw failure
            }
            joinReader(outJob, callLabel)
            joinReader(errJob, callLabel)

            ProcessResult(
                exitCode = process.exitValue(),
                stdout = synchronized(stdout) { stdout.toString() },
                stderr = synchronized(stderr) { stderr.toString() }
            ).also { result ->
                ApporaLog.engine(
                    command = "$callLabel${if (args.size > 1) " ${args[1]}" else ""}",
                    exitCode = result.exitCode,
                    durationMs = System.currentTimeMillis() - startedAt,
                    stdoutBytes = result.stdout.length,
                    stderrTail = result.stderr.takeLast(500)
                )
            }
        } finally {
            completed = true
            watchdog.cancel()
            // A normally exited process is already gone; a cancelled or failed
            // call may still have one running, and it must not outlive the call.
            runCatching { if (process.isAlive) process.destroyForcibly() }
        }
    }

    /**
     * Drains one engine stream into [sink], forwarding each line to [onLine]
     * (stderr only). Interruptions are EXPECTED here: when the watchdog or
     * timeout destroys the process while a reader is blocked in readLine(),
     * Android throws InterruptedIOException("read interrupted by close() on
     * another thread"). That is the normal end of a cancelled or timed-out
     * call — whatever was captured so far is the final output — and must
     * never escape as an unhandled exception.
     */
    private fun drain(stream: InputStream, sink: StringBuilder, onLine: ((String) -> Unit)?) {
        try {
            stream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    synchronized(sink) { sink.appendLine(line) }
                    onLine?.invoke(line)
                }
            }
        } catch (error: IOException) {
            // Stream closed concurrently (destroy/timeout/cancel): end of
            // stream, not an error.
        } catch (error: Exception) {
            ApporaLog.d(
                "ENGINE",
                "stream reader stopped: ${error.javaClass.simpleName}: ${error.message ?: ""}"
            )
        }
    }

    /**
     * Waits (bounded) for a reader job after the process itself has exited
     * or been destroyed. The pipe should already be at EOF, so the reader
     * finishes in milliseconds; the bound only protects against a leaked
     * child keeping the pipe open, which would otherwise hang the call
     * forever. The reader was already drained up to the interruption point,
     * so skipping the straggler never loses output.
     */
    private suspend fun joinReader(job: Job, callLabel: String) {
        val completed = withTimeoutOrNull(2_000) { job.join(); true } ?: false
        if (!completed) {
            ApporaLog.w("ENGINE", "exec $callLabel: stream reader still open after 2s (leaked child?) — continuing")
        }
    }

    private fun baseEnvironment(stateDir: File, passphrase: String): Map<String, String> = buildMap {
        put("HOME", stateDir.absolutePath)
        put("XDG_STATE_HOME", File(stateDir, "state").absolutePath)
        put("XDG_CACHE_HOME", engineCacheDir.absolutePath)
        put("XDG_DATA_HOME", File(stateDir, "data").absolutePath)
        put("IPATOOL_KEYCHAIN_PASSPHRASE", passphrase)
        put("IPATOOL_PROGRESS", "1")
        put("TMPDIR", context.cacheDir.absolutePath)
        put("PATH", "/system/bin:/system/xbin")
        put("ANDROID_DATA", "/data")
        put("ANDROID_ROOT", "/system")
        put("EXTERNAL_STORAGE", "/sdcard")
        put("LANG", "C.UTF-8")
        put("NO_COLOR", "1")
        if (proxy.isNotBlank()) {
            put("HTTPS_PROXY", proxy)
            put("HTTP_PROXY", proxy)
            put("https_proxy", proxy)
            put("http_proxy", proxy)
        }
    }

    private fun directorySize(dir: File): Long =
        dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    private data class ProcessResult(val exitCode: Int, val stdout: String, val stderr: String) {
        fun objects(): List<JsonObject> = json.parseToJsonStream(stdout)
        fun successObject(): JsonObject? = engineSuccessObject(stdout)

        /**
         * The engine's authoritative failure signals are JSON objects on stdout:
         * a `level:"error"` line or a `success:false` line. Stderr only carries
         * progress/status chatter (APPORA_STATUS, APPORA_PROGRESS_*, go runtime
         * noise), so an error is fabricated from raw stderr ONLY when there is
         * no JSON error AND no success object AND stderr has real content left
         * after the known status lines are stripped. Previously, every
         * successful engine call that streamed a status line (for example
         * `APPORA_STATUS sap=cached`) was misread as an engine error.
         */
        fun errorObject(): JsonObject? = engineErrorObject(stdout, stderr)

        fun lastObject(): JsonObject? = objects().lastOrNull()
    }

    private fun JsonObject.errorText(): String =
        str("error")?.takeIf { it.isNotBlank() }
            ?: str("message")?.takeIf { it.isNotBlank() }
            ?: "Apple request failed"

    companion object {
        const val ENGINE_SONAME = "libappora-engine.so"

    /**
     * Accepts both the CLI shape (`id`, `name`, `bundleID`) and the MCP shape
     * (`trackId`, `trackName`, `bundleId`) so engine-side refactors can not
     * silently break result parsing.
     */
    internal fun parseEngineApp(element: JsonElement): EngineApp? {
        val item = element as? JsonObject ?: return null
        val id = item.long("id") ?: item.long("trackId")
            ?: item.str("trackId")?.toLongOrNull()
            ?: return null
        return EngineApp(
            id = id,
            bundleId = item.str("bundleID").orEmpty()
                .ifBlank { item.str("bundleId").orEmpty() }
                .ifBlank { item.str("bundle_identifier").orEmpty() },
            name = item.str("name").orEmpty()
                .ifBlank { item.str("trackName").orEmpty() }
                .ifBlank { "App $id" },
            version = item.str("version").orEmpty(),
            price = item.double("price") ?: 0.0,
            purchaseDate = item.str("purchaseDate"),
            platforms = (item["platforms"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?: emptyList()
        )
    }

    /**
     * Translates one engine stderr line into a sign-in stage, or null when the
     * line is not a setup status (ordinary log noise, download progress).
     *
     * The engine prints exactly these forms while signing in:
     * `APPORA_STATUS sap=<state>`, `APPORA_PROGRESS_SAP read=<bytes>`,
     * `APPORA_STATUS unicorn=<state>` and
     * `APPORA_PROGRESS_UNICORN total=<bytes> offset=<bytes>`. A state the app
     * does not know yields null, so an engine update can never turn an unknown
     * word into a wrong stage.
     */
    internal fun parseSetupLine(line: String): SetupProgress? {
        if (!line.startsWith("APPORA_")) return null
        return when {
            line.startsWith("APPORA_STATUS sap=") -> when (statusValue(line)) {
                "cached" -> SetupProgress(SetupStage.COMPONENTS_READY)
                "bootstrap" -> SetupProgress(SetupStage.FETCHING_COMPONENTS)
                else -> null
            }

            line.startsWith("APPORA_PROGRESS_SAP read=") ->
                numberAfter(line, "read=")
                    ?.let { SetupProgress(SetupStage.FETCHING_COMPONENTS, transferredBytes = it) }

            line.startsWith("APPORA_STATUS unicorn=") -> when (statusValue(line)) {
                "bootstrap" -> SetupProgress(SetupStage.FETCHING_RUNTIME)
                else -> null
            }

            line.startsWith("APPORA_PROGRESS_UNICORN ") -> {
                val total = numberAfter(line, "total=")
                val offset = numberAfter(line, "offset=")
                when {
                    total == null || total <= 0L -> SetupProgress(SetupStage.FETCHING_RUNTIME)
                    offset == null -> SetupProgress(SetupStage.FETCHING_RUNTIME, totalBytes = total)
                    // The runtime has arrived completely: what follows is the
                    // sign-in itself.
                    offset >= total -> SetupProgress(SetupStage.SIGNING_IN)
                    else -> SetupProgress(SetupStage.FETCHING_RUNTIME, offset, total)
                }
            }

            else -> null
        }
    }

    /** The word after the `=` of an `APPORA_STATUS` line. */
    private fun statusValue(line: String): String = line.substringAfter('=', "").trim()

    /** The integer following [key] (which ends with `=`) up to the next space, or null. */
    private fun numberAfter(line: String, key: String): Long? =
        line.substringAfter(key, "")
            .substringBefore(' ')
            .trim()
            .toLongOrNull()
            ?.takeIf { it >= 0L }

        private const val DEFAULT_TIMEOUT_MS = 120_000L
        private const val AUTH_TIMEOUT_MS = 10 * 60_000L

        /** No engine output for this long during sign-in ends the sign-in with an error. */
        private const val AUTH_IDLE_TIMEOUT_MS = 10 * 60_000L

        /** First success object on stdout, if any. */
        internal fun engineSuccessObject(stdout: String): JsonObject? =
            json.parseToJsonStream(stdout)
                .firstOrNull { it["success"]?.jsonPrimitive?.booleanOrNull == true }

        /**
         * Pure classification of an engine run into an error object, using the
         * output contract observed from the real engine:
         * 1. a `level:"error"` JSON line on stdout is the error;
         * 2. otherwise a `success:false` JSON line is the error;
         * 3. otherwise a `success:true` line means no error at all, even when
         *    stderr streamed APPORA_* progress chatter;
         * 4. otherwise stderr (with progress chatter stripped) carries the
         *    failure text, typically a native crash or usage error.
         */
        internal fun engineErrorObject(stdout: String, stderr: String): JsonObject? {
            val objects = json.parseToJsonStream(stdout)
            objects.firstOrNull { it["level"]?.jsonPrimitive?.contentOrNull == "error" }
                ?.let { return it }
            objects.firstOrNull { it["success"]?.jsonPrimitive?.booleanOrNull == false }
                ?.let { return it }
            if (objects.any { it["success"]?.jsonPrimitive?.booleanOrNull == true }) return null
            val significant = stderr.lineSequence()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .filterNot { line ->
                    line.startsWith("APPORA_") ||
                        line.startsWith("linker:") ||
                        line.startsWith("CANNOT LINK") ||
                        line.contains("verbose logs", ignoreCase = true)
                }
                .toList()
            if (significant.isEmpty()) return null
            return JsonObject(
                mapOf("error" to JsonPrimitive(significant.joinToString("\n").take(800)))
            )
        }


        /** First sign-in may stream Apple's macOS restore image to extract the
         *  pinned SAP frameworks, which can legitimately take a long time. */
        private const val SAP_BOOTSTRAP_TIMEOUT_MS = 45 * 60_000L
        private const val ACQUIRE_TIMEOUT_MS = 3 * 60_000L
        private const val METADATA_TIMEOUT_MS = 3 * 60_000L
        private const val DOWNLOAD_TIMEOUT_MS = 45 * 60_000L

        /** How often the staging files are polled for download progress. */
        private const val PROGRESS_POLL_MS = 250L

        /** Slice of the engine wait; cancellation is noticed within one slice. */
        private const val WAIT_SLICE_MS = 250L

        private const val ENGINE_PREFS = "appora_engine"
        private const val BOOTSTRAP_BYTES = "bootstrap_bytes"

        private val SAP_ASSET_FILES = listOf(
            "AppleMediaServices", "commerce", "adid", "CoreFP", "CoreFP.icxs",
            "fairplayd", "FairPlayIOKit"
        )

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        private fun Json.parseToJsonStream(raw: String): List<JsonObject> =
            raw.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("{") && it.endsWith("}") }
                .mapNotNull { line ->
                    runCatching { parseToJsonElement(line).jsonObject }.getOrNull()
                }
                .toList()
    }
}

private fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.longOrNull

private fun JsonObject.double(key: String): Double? =
    (this[key] as? JsonPrimitive)?.doubleOrNull
