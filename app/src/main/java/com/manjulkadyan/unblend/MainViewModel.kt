package com.manjulkadyan.unblend

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.manjulkadyan.unblend.core.Detection
import com.manjulkadyan.unblend.core.FaceBlur
import com.manjulkadyan.unblend.core.Oval
import com.manjulkadyan.unblend.core.MarkShape
import com.manjulkadyan.unblend.core.MarkedArea
import com.manjulkadyan.unblend.core.MovingArea
import com.manjulkadyan.unblend.core.PhotoLocation
import com.manjulkadyan.unblend.core.Region
import com.manjulkadyan.unblend.core.OverlayMark
import com.manjulkadyan.unblend.core.RemovalCheck
import com.manjulkadyan.unblend.core.Removal
import com.manjulkadyan.unblend.core.StaticMarkLearner
import com.manjulkadyan.unblend.core.TextMask
import com.manjulkadyan.unblend.core.VideoFix
import com.manjulkadyan.unblend.core.WatermarkEraser
import com.manjulkadyan.unblend.monetize.Ads
import com.manjulkadyan.unblend.monetize.Billing
import com.manjulkadyan.unblend.monetize.Ev
import com.manjulkadyan.unblend.monetize.PaywallSource
import com.manjulkadyan.unblend.monetize.RemoteFlags
import com.manjulkadyan.unblend.monetize.Telemetry
import com.manjulkadyan.unblend.ui.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val context get() = getApplication<Application>()
    private val eraser = WatermarkEraser()
    private val learner = StaticMarkLearner()
    val models = ModelStore(app)
    private val aiFill = AiFill(app, models)
    private val objectModels = ObjectModels(app, models)
    private val prefs = Prefs(app)

    /** One heavy decode at a time keeps memory predictable on 4096 px images. */
    private val heavy = Semaphore(1)
    private var nextId = 1L
    /** Numbers the cached copies. Each edit gets its own file, so undo never points at a newer one. */
    private val nextCopy = AtomicLong(1)

    var items by mutableStateOf(listOf<Item>()); private set
    var backStack by mutableStateOf(listOf<Screen>(Screen.Home)); private set
    var editor by mutableStateOf<EditorState?>(null); private set
    var batch by mutableStateOf<BatchState?>(null); private set
    var saveSheet by mutableStateOf<SaveRequest?>(null); private set
    private var freeLimitState by mutableStateOf<SaveRequest?>(null)
    /** The free-limit sheet. While it is open, no app open ad covers it. */
    var freeLimit: SaveRequest?
        get() = freeLimitState
        private set(v) {
            freeLimitState = v
            Ads.freeLimitOpen = v != null
        }
    var proSheet by mutableStateOf(false); private set
    /** Where the open paywall came from, sent with every paywall and purchase event. */
    private var paywallSource: String? = null
    /** The plan picked in the open paywall. */
    var plan by mutableStateOf(defaultPlan()); private set
    private var planTouched = false
    /** Every file of the batch that reached the free limit, so the sheet shows saved and waiting files. */
    var limitBatch by mutableStateOf(listOf<Long>()); private set
    /** Files that wait for a free save or an ad. Cleared when they save. */
    var waiting by mutableStateOf(setOf<Long>()); private set
    /** Free saves left today. [Int.MAX_VALUE] for Pro. */
    var savesLeft by mutableStateOf(prefs.savesLeftToday()); private set
    var snack by mutableStateOf<Snack?>(null); private set
    /** The "Leave without saving?" sheet is open. */
    var confirmLeave by mutableStateOf(false); private set
    /** The sheet that offers an AI model download is open. */
    var modelRequest by mutableStateOf<ModelRequest?>(null); private set
    /** Space taken by downloaded AI models. */
    var modelBytes by mutableStateOf(models.usedBytes()); private set
    private var modelReady: () -> Unit = {}
    private var modelQuick: (() -> Unit)? = null
    private var modelJob: Job? = null
    /** The person chose the quick fill, so the app does not ask again until it restarts. */
    private var preferQuickFill = false

    var theme by mutableStateOf(prefs.theme); private set
    var format by mutableStateOf(prefs.format); private set
    var naming by mutableStateOf(prefs.naming); private set
    var pro by mutableStateOf(Billing.pro.value); private set
    /** Local prices from Google Play, when RevenueCat has loaded them. */
    var prices by mutableStateOf(Billing.prices.value); private set
    /** The plan behind Pro. Null for free users and while RevenueCat has not said. */
    var proPlan by mutableStateOf(Billing.plan.value); private set
    /** False in a build without a RevenueCat key: nothing can be bought. */
    val billingReady: Boolean get() = Billing.ready
    /** True while a purchase or a restore is running. */
    var billingBusy by mutableStateOf(false); private set
    /**
     * How the last purchase on the open paywall ended, if not in Pro. The paywall shows it itself,
     * because it covers the message at the bottom of the screen.
     */
    var purchaseNote by mutableStateOf<Int?>(null); private set
    var hasSaved by mutableStateOf(prefs.hasSaved); private set
    var recent by mutableStateOf(listOf<RecentEntry>()); private set

    /** One-shot requests the UI carries out, since they need the activity. */
    var pickRequested by mutableStateOf(false); private set
    var askNotifications by mutableStateOf(false); private set
    var askReview by mutableStateOf(false); private set
    var askInterstitial by mutableStateOf(false); private set
    /** A snackbar to show after the current one, for example an upsell after "Saved". */
    private var nextSnack: Snack? = null
    private val upsellsShown = HashSet<String>()
    /** The next save runs on saves from a rewarded ad, so it is not "the last free save". */
    private var savingOnReward = false

    private val recentStore = RecentStore(app)

    /**
     * Cached files of results already saved, shared or copied: each counts once against the free
     * saves. Files and not [Cleaned] objects, since looking at another frame of a video makes a new one.
     */
    private val exported = HashSet<File>()

    /** Photos already saved without their hidden data. A second copy of one is free. */
    private val savedWithoutData = HashSet<Long>()
    /** True while a copy without hidden data is being written. */
    var savingWithoutData by mutableStateOf(false); private set

    private var batchJob: Job? = null
    private var editorJob: Job? = null
    private var facesJob: Job? = null

    val screen: Screen get() = backStack.last()

    /** Declared before init, which hands it to [WorkProgress]. */
    private val workTimeout: () -> Unit = { onWorkTimeout() }

    init {
        refreshRecent()
        viewModelScope.launch { Billing.pro.collect { pro = it; refreshQuota(); if (it) onPendingPaid() } }
        Telemetry.userProperty("install_days_bucket", installDaysBucket())
        Telemetry.customKey("screen", "Home")
        viewModelScope.launch { Billing.prices.collect { prices = it } }
        viewModelScope.launch { Billing.plan.collect { proPlan = it } }
        WorkProgress.onTimeout = workTimeout
    }

    /**
     * Android stopped the background service at its time limit. Stop the work the way the
     * Stop button does: files already saved stay saved, and the screen shows where it ended.
     */
    private fun onWorkTimeout() {
        if (batch?.running == true) stopBatch()
        val e = editor
        if (e != null && e.working && editorJob?.isActive == true && item(e.id)?.kind == Kind.VIDEO) {
            editorJob?.cancel()
            editor = e.copy(working = false, progress = null)
            snack = Snack.RemoveFailed(item(e.id)?.name.orEmpty(), video = true)
        }
    }

    /** Asks RevenueCat for Pro and prices again, for a paywall that opens before they load. */
    fun refreshBilling() {
        viewModelScope.launch { Billing.refresh() }
    }

    fun item(id: Long): Item? = items.firstOrNull { it.id == id }

    // Navigation ---------------------------------------------------------------

    fun navigate(s: Screen) {
        backStack = backStack + s
        onScreen()
    }

    fun back(): Boolean {
        if (screen == Screen.Queue) {
            leaveQueue()
            return true
        }
        if (backStack.size <= 1) return false
        val leaving = backStack.last()
        backStack = backStack.dropLast(1)
        if (leaving is Screen.Editor) closeEditor()
        onScreen()
        return true
    }

    /** Crash reports carry the last screen. The free saves count can change at midnight. */
    private fun onScreen() {
        Telemetry.customKey("screen", screen::class.simpleName ?: "Unknown")
        refreshQuota()
    }

    /** Goes from the file list to Home. Asks first when cleaned copies would be lost. */
    fun leaveQueue() {
        val unsaved = items.any { val c = it.cleaned; c != null && c.file !in exported }
        if (unsaved || batch?.running == true) confirmLeave = true else closeQueue()
    }

    fun stayInQueue() { confirmLeave = false }

    fun closeQueue() {
        confirmLeave = false
        batchJob?.cancel()
        batch = null
        items = emptyList()
        waiting = emptySet()
        limitBatch = emptyList()
        backStack = listOf(Screen.Home)
        onScreen()
        viewModelScope.launch(Dispatchers.IO) {
            File(context.cacheDir, "cleaned").listFiles()?.forEach { it.delete() }
            File(context.cacheDir, Exporter.PASTE_DIR).listFiles()?.forEach { it.delete() }
        }
        refreshRecent()
    }

    fun openSettings() {
        navigate(Screen.Settings)
    }

    // Adding and scanning -------------------------------------------------------

    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val known = items.map { it.uri }.toSet()
        val fresh = uris.distinct().filter { it !in known }.map { uri ->
            val mime = context.contentResolver.getType(uri)
            val name = ImageIo.displayName(context.contentResolver, uri)
            val kind = if (mime?.startsWith("video/") == true) Kind.VIDEO else Kind.IMAGE
            Item(id = nextId++, uri = uri, name = name, mime = mime, kind = kind)
        }
        if (fresh.isEmpty()) return
        items = items + fresh
        fresh.count { it.kind == Kind.IMAGE }.takeIf { it > 0 }?.let { Telemetry.event(Ev.IMAGE_OPENED, "count" to it) }
        fresh.count { it.kind == Kind.VIDEO }.takeIf { it > 0 }?.let { Telemetry.event(Ev.VIDEO_OPENED, "count" to it) }
        if (screen == Screen.Home) backStack = listOf(Screen.Queue)
        fresh.forEach { scan(it) }
    }

    fun removeItem(id: Long) {
        items = items.filterNot { it.id == id }
        if (items.isEmpty()) closeQueue()
    }

    private fun scan(item: Item) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.Default) {
                heavy.withPermit { runCatching { if (item.kind == Kind.VIDEO) scanVideo(item) else scanImage(item) } }
            }.getOrElse { item.copy(scan = Scan.CantOpen(R.string.cant_open_detail)) }
            val kind = if (item.kind == Kind.VIDEO) "video" else "image"
            when (updated.scan) {
                is Scan.Found -> Telemetry.event(Ev.MARK_FOUND, "kind" to kind, "exact" to (updated.detection != null))
                Scan.NotFound -> Telemetry.event(Ev.NO_MARK, "kind" to kind)
                else -> Unit
            }
            replace(item.id) { cur -> updated.copy(cleaned = cur.cleaned, savedUri = cur.savedUri, keptOriginal = cur.keptOriginal) }
        }
    }

    private fun scanImage(item: Item): Item {
        val bytes = ImageIo.fileSize(context.contentResolver, item.uri)
        val source = SourceCheck.inspect(context.contentResolver, item.uri, item.name, item.mime)
        val bmp = ImageIo.decode(context.contentResolver, item.uri)
        val all = eraser.detectAll(ImageIo.toRgb(bmp))
        val thumb = ImageIo.thumbnail(bmp, 192)
        val out = item.copy(
            width = bmp.width, height = bmp.height, bytes = bytes, thumb = thumb, source = source,
            photo = PhotoDataIo.read(context.contentResolver, item.uri),
            scan = if (all.isNotEmpty()) Scan.Found(all[0], all) else Scan.NotFound,
        )
        if (thumb !== bmp) bmp.recycle()
        return out
    }

    private fun scanVideo(item: Item): Item {
        val bytes = ImageIo.fileSize(context.contentResolver, item.uri)
        val probe = VideoIo.probe(context, item.uri)
        val base = item.copy(
            width = probe.width, height = probe.height, bytes = bytes, durationMs = probe.durationMs,
            thumb = ImageIo.thumbnail(probe.poster, 192),
            source = SourceCheck.inspect(context.contentResolver, item.uri, item.name, item.mime),
        )
        if (probe.rotation % 360 != 0) return base.copy(scan = Scan.CantOpen(R.string.cant_open_rotated))
        val sample = VideoIo.sample(context, item.uri, probe.durationMs, probe.width, probe.height)
        // The sparkle template first, since it restores exactly. Then any still mark the
        // frames give away, such as the "Veo" word on Gemini videos.
        val d = sample.mean?.let { eraser.detect(it) }
        if (d != null) return base.copy(scan = Scan.Found(d))
        val learned = sample.corners
            .mapNotNull { c -> learner.learn(c.frames, c.x, c.y) }
            .minByOrNull { it.edgeRatio }
        return base.copy(scan = if (learned != null) Scan.Found(null, learned.mark) else Scan.NotFound)
    }

    private inline fun replace(id: Long, f: (Item) -> Item) {
        items = items.map { if (it.id == id) f(it) else it }
    }

    // Editor --------------------------------------------------------------------

    fun openEditor(id: Long) {
        val item = item(id) ?: return
        if (item.scan is Scan.Checking || item.scan is Scan.CantOpen) return
        // Marks on videos are mostly words, which a box covers in one go.
        val time = VideoIo.posterTimeUs(item.durationMs)
        editor = EditorState(id, tool = if (item.kind == Kind.VIDEO) MarkTool.BOX else MarkTool.BRUSH, frameTimeUs = time)
        navigate(Screen.Editor(id))
        editorJob?.cancel()
        editorJob = viewModelScope.launch {
            val versions = withContext(Dispatchers.Default) {
                heavy.withPermit {
                    runCatching {
                        val original = loadOriginal(item)
                        val list = mutableListOf(Version(original, null))
                        item.cleaned?.let { c -> list += versionAt(original, c, time) }
                        list
                    }.getOrNull()
                }
            }
            if (versions == null) {
                snack = Snack.RemoveFailed(item.name, item.kind == Kind.VIDEO)
                back()
                return@launch
            }
            editor = editor?.copy(
                loading = false, versions = versions, index = versions.size - 1,
                view = if (versions.size > 1) EditView.COMPARE else EditView.EDIT,
            )
        }
    }

    private fun loadOriginal(item: Item): Bitmap =
        if (item.kind == Kind.VIDEO) VideoIo.probe(context, item.uri).poster
        else ImageIo.decode(context.contentResolver, item.uri)

    /** Image: the cached copy. Video: the [original] frame at [timeUs] with the same fix applied. */
    private fun versionAt(original: Bitmap, c: Cleaned, timeUs: Long): Version {
        val fix = c.fix ?: return Version(ImageIo.readCache(c.file), c)
        val rgb = ImageIo.toRgb(original)
        fix.apply(rgb, timeUs)
        return Version(ImageIo.toBitmap(rgb), describe(fix, c.file, timeUs))
    }

    private var frameJob: Job? = null

    /** Shows another frame of the video, before and after, to mark on or to check. */
    fun pickFrame(timeUs: Long) {
        val e = editor ?: return
        val item = item(e.id) ?: return
        if (item.kind != Kind.VIDEO || e.working || e.loading) return
        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            val versions = withContext(Dispatchers.Default) {
                heavy.withPermit {
                    runCatching {
                        VideoIo.still(context, item.uri, timeUs)?.let { still ->
                            e.versions.map { v -> v.cleaned?.let { versionAt(still, it, timeUs) } ?: Version(still, null) }
                        }
                    }.getOrNull()
                }
            }
            val cur = editor ?: return@launch
            // A fill that started meanwhile belongs to the frame that was on show.
            if (versions == null || cur.id != e.id || cur.working || cur.versions !== e.versions) return@launch
            editor = cur.copy(versions = versions, frameTimeUs = timeUs)
            // The same file seen at another time, so what was saved stays saved.
            replace(e.id) { it.copy(cleaned = versions[cur.index].cleaned) }
        }
    }

    fun setFollow(on: Boolean) {
        editor = editor?.copy(follow = on)
    }

    private fun closeEditor() {
        editorJob?.cancel()
        tapJob?.cancel()
        textJob?.cancel()
        facesJob?.cancel()
        // Bitmaps are left to the garbage collector: a frame may still be drawing them.
        editor = null
        // Frees the model's memory once a tap that is still running has ended.
        viewModelScope.launch(Dispatchers.Default) { heavy.withPermit { objectModels.close() } }
        // Waits for a running fill to stop, so not on the main thread.
        viewModelScope.launch(Dispatchers.Default) { aiFill.close() }
    }

    fun setMode(mode: EditMode) {
        val e = editor ?: return
        if (mode.photoOnly && item(e.id)?.kind == Kind.VIDEO) return
        val cleaned = e.current?.cleaned != null
        tapJob?.cancel()
        editor = e.copy(tap = null, mode = mode, view = if (mode == EditMode.AUTO && cleaned) EditView.COMPARE else EditView.EDIT)
        if (mode == EditMode.TEXT && e.text !is TextSearch.Found) findText()
        if (mode == EditMode.FACES) findFaces()
    }

    fun toggleMarkOverlay() {
        editor = editor?.let { it.copy(showMark = !it.showMark) }
    }

    /** Moves the mark to the next place the template matched. Only before anything is removed. */
    fun nextSpot() {
        val e = editor ?: return
        if (e.working || e.current?.cleaned != null) return
        val item = item(e.id) ?: return
        val found = item.scan as? Scan.Found ?: return
        val all = found.candidates
        if (all.size < 2) return
        val next = all[(all.indexOf(found.detection) + 1) % all.size]
        replace(e.id) { it.copy(scan = Scan.Found(next, all), keptOriginal = false) }
        editor = e.copy(showMark = true)
    }

    fun setView(view: EditView) {
        val e = editor ?: return
        if (view == EditView.COMPARE && e.view != EditView.COMPARE) Telemetry.event(Ev.COMPARE_OPENED)
        editor = e.copy(view = view)
    }

    /** Plays the cleaned video, or goes back to comparing. */
    fun togglePlay() {
        val e = editor ?: return
        val open = e.view != EditView.PLAY
        if (open) Telemetry.event(Ev.PREVIEW_PLAYED)
        editor = e.copy(view = if (open) EditView.PLAY else EditView.COMPARE)
    }

    fun playFailed() {
        editor = editor?.copy(view = EditView.COMPARE)
        snack = Snack.Message(R.string.play_failed)
    }

    fun toggleChanges() {
        val e = editor ?: return
        val open = e.view != EditView.CHANGES
        if (open) Telemetry.event(Ev.SHOW_CHANGES_OPENED)
        editor = e.copy(view = if (open) EditView.CHANGES else EditView.COMPARE)
    }

    fun undo() {
        val e = editor ?: return
        if (!e.canUndo) return
        Telemetry.event(Ev.UNDO)
        if (e.shapes.isEmpty()) return moveTo(e.index - 1)
        editor = e.copy(shapes = e.shapes.dropLast(1), undoneShapes = e.undoneShapes + e.shapes.last())
        recountMarked()
    }

    fun redo() {
        val e = editor ?: return
        if (!e.canRedo) return
        if (e.undoneShapes.isEmpty()) return moveTo(e.index + 1)
        editor = e.copy(shapes = e.shapes + e.undoneShapes.last(), undoneShapes = e.undoneShapes.dropLast(1))
        recountMarked()
    }

    private fun moveTo(index: Int) {
        val e = editor ?: return
        if (index !in e.versions.indices || e.working) return
        val v = e.versions[index]
        editor = e.copy(
            index = index, view = if (v.cleaned != null) EditView.COMPARE else EditView.EDIT,
            mode = if (v.cleaned != null) EditMode.AUTO else e.mode,
            shapes = emptyList(), undoneShapes = emptyList(), markedPixels = 0,
            objects = emptyList(), tap = null, text = null,
            faces = null, facesFailed = false, facesDownloading = false,
        )
        setCleaned(e.id, v.cleaned)
        if (editor?.mode == EditMode.TEXT) findText()
        if (editor?.mode == EditMode.FACES) findFaces()
    }

    /** A different version is not the one that was saved, so the "Saved" note goes away. */
    private fun setCleaned(id: Long, c: Cleaned?) = replace(id) {
        if (it.cleaned === c) it else it.copy(cleaned = c, savedUri = null)
    }

    fun removeMark() {
        val e = editor ?: return
        val item = item(e.id) ?: return
        val m = item.mark ?: return
        val base = e.current ?: return
        runEdit(e, item) { onProgress ->
            if (item.kind == Kind.VIDEO) fixVideo(item, e, addMark(base.cleaned, m), onProgress)
            else withContext(Dispatchers.Default) {
                heavy.withPermit { removeImage(item, base, item.detection!!) }
            }
        }
    }

    /**
     * Runs [work] with the editor busy and adds its result as a new version. A null result means
     * the smear guard kept the original. Videos also show progress and go on in the background.
     */
    private fun runEdit(e: EditorState, item: Item, work: suspend (onProgress: (Float) -> Unit) -> Version?) {
        val video = item.kind == Kind.VIDEO
        editor = e.copy(working = true, progress = if (video) 0f else null)
        val run = if (video) {
            maybeAskNotifications()
            WorkProgress.start(context, WorkProgress.Status(0, 1, 0f, item.name))
        } else 0L
        var done = false
        editorJob = viewModelScope.launch {
            val result = runCatching {
                work { p ->
                    editor = editor?.copy(progress = p, finding = false)
                    WorkProgress.update(run, WorkProgress.Status(0, 1, p, item.name))
                }
            }
            done = result.isSuccess
            val cur = editor ?: return@launch
            result.onSuccess { v ->
                if (v == null) {
                    // The smear guard: keep what the person has, and say why.
                    editor = cur.copy(working = false, progress = null)
                    replace(e.id) { it.copy(keptOriginal = true) }
                    snack = Snack.KeptOriginal(item.name)
                } else {
                    pushVersion(cur, v)
                }
            }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    editor = cur.copy(working = false, progress = null)
                    snack = if (err is NotFollowed) Snack.Message(R.string.follow_failed)
                    else Snack.RemoveFailed(item.name, item.kind == Kind.VIDEO)
                }
        }
        // Runs however the job ends, including when the editor is closed mid-way.
        if (video) editorJob?.invokeOnCompletion { WorkProgress.end(run, if (done) 1 else 0) }
    }

    /** Exports the video with [fix] and makes the matching still for the editor. */
    private suspend fun fixVideo(item: Item, e: EditorState, fix: VideoFix, onProgress: (Float) -> Unit): Version {
        val c = removeVideo(item, fix, e.frameTimeUs, onProgress)
        return withContext(Dispatchers.Default) { versionAt(e.versions[0].image, c, e.frameTimeUs) }
    }

    private fun pushVersion(e: EditorState, v: Version) {
        val kept = e.versions.take(e.index + 1)
        // Drop the redo branch, and cap memory by trimming the oldest edits but never the original.
        var list = kept + v
        val bytes = v.image.width.toLong() * v.image.height * 4
        val cap = (HISTORY_BYTES / bytes.coerceAtLeast(1)).coerceIn(MIN_VERSIONS.toLong(), MAX_VERSIONS.toLong())
        while (list.size > cap) list = listOf(list[0]) + list.drop(2)
        editor = e.copy(
            versions = list, index = list.size - 1, view = EditView.COMPARE, mode = EditMode.AUTO,
            working = false, progress = null,
            shapes = emptyList(), undoneShapes = emptyList(), markedPixels = 0,
            objects = emptyList(), tap = null, text = null,
            faces = null, facesFailed = false, facesDownloading = false,
        )
        setCleaned(e.id, v.cleaned)
    }

    /** Removing the mark from a video keeps what was already marked by hand on it. */
    private fun addMark(c: Cleaned?, m: OverlayMark) = VideoFix(m, c?.fix?.area, c?.fix?.moving.orEmpty())

    /** Removes the mark, or returns null when the result would look worse than [base]. */
    private fun removeImage(item: Item, base: Version, d: Detection): Version? {
        val input = ImageIo.toRgb(base.image)
        // Pixels an earlier edit filled hold no mark any more, so undoing the blend there would darken them.
        val filled = base.cleaned?.filledArea
        val removal = eraser.remove(input, d, filled)
        if (RemovalCheck.assess(input, removal.image, d, filled).worse) return null
        filled?.let { eraser.refill(removal.image, d, it, aiFill.filler()) }
        val bmp = ImageIo.toBitmap(removal.image)
        val file = ImageIo.writeCache(context, "item${item.id}_v${nextCopy.getAndIncrement()}", bmp)
        val cleaned = Cleaned(file, removal.method, removal.changedPixels, removal.filledPixels, removal.region, removal.filled, markRemoved = true)
        return Version(bmp, merge(base.cleaned, cleaned))
    }

    /** Always starts from the original video, so a second fix never re-encodes a re-encoded copy. */
    @OptIn(UnstableApi::class)
    private suspend fun removeVideo(item: Item, fix: VideoFix, timeUs: Long, onProgress: (Float) -> Unit): Cleaned {
        val out = File(File(context.cacheDir, "cleaned"), "item${item.id}_v${nextCopy.getAndIncrement()}.mp4")
        VideoRemover.remove(context, item.uri, fix, out, onProgress)
        return describe(fix, out, timeUs)
    }

    /** What [fix] changed, as seen on the frame at [timeUs]. */
    private fun describe(fix: VideoFix, out: File, timeUs: Long): Cleaned {
        val marked = fix.mark?.let { m ->
            // A learned shape is itself an estimate, so the result is never called exact.
            val method = if (m.learned) Removal.Method.PARTLY_ESTIMATED else Removal.Method.EXACT
            Cleaned(out, method, m.coverage, 0, m.region, BooleanArray(m.width * m.height), fix = fix, markRemoved = true)
        }
        // A moving mark that is not on this frame is shown where it was drawn.
        val areas = listOfNotNull(fix.area) + fix.moving.map { it.at(timeUs) ?: it.area }
        val filled = areas.map { Cleaned(out, Removal.Method.ESTIMATED, it.count, it.count, it.region, it.mask, fix = fix) }
        return (listOfNotNull(marked) + filled).reduce { a, b -> merge(a, b) }
    }

    // Marking by hand

    fun setTool(tool: MarkTool) {
        editor = editor?.copy(tool = tool)
    }

    fun addShape(shape: MarkShape) {
        val e = editor ?: return
        if (e.working) return
        // Nothing to erase yet.
        if (e.shapes.isEmpty() && shape is MarkShape.Stroke && shape.erase) return
        editor = e.copy(shapes = e.shapes + shape, undoneShapes = emptyList())
        recountMarked()
    }

    fun setBrushSize(px: Float) {
        editor = editor?.copy(brushPx = px)
    }

    fun clearShapes() {
        countJob?.cancel()
        editor = editor?.copy(shapes = emptyList(), undoneShapes = emptyList(), markedPixels = 0)
    }

    private var countJob: Job? = null

    private fun recountMarked() {
        val e = editor ?: return
        val img = e.current?.image ?: return
        countJob?.cancel()
        countJob = viewModelScope.launch {
            val n = withContext(Dispatchers.Default) { MarkedArea.of(e.shapes, img.width, img.height)?.count ?: 0 }
            editor = editor?.copy(markedPixels = n)
        }
    }

    /** Fills what was marked by hand: in the image, or in every frame of the video. */
    fun fillMarked() {
        val e = editor ?: return
        val item = item(e.id) ?: return
        val base = e.current ?: return
        if (e.shapes.isEmpty() || e.working) return
        val w = base.image.width
        val h = base.image.height
        if (e.markedPixels >= w * h) {
            snack = Snack.Message(R.string.marked_everything)
            return
        }
        Telemetry.event(Ev.BRUSH_USED, "strokes" to e.shapes.size, "kind" to if (item.kind == Kind.VIDEO) "video" else "image", "follow" to e.follow)
        if (item.kind == Kind.IMAGE) {
            fillMask("brush") { iw, ih -> MarkedArea.of(e.shapes, iw, ih)?.fullMask(iw, ih) ?: error("Nothing is marked") }
            return
        }
        runEdit(e, item) { onProgress ->
            val area = withContext(Dispatchers.Default) { MarkedArea.of(e.shapes, w, h, e.frameTimeUs) }
                ?: error("Nothing is marked")
            // Keep what the current version already fixed and add the new area to it.
            val before = base.cleaned?.fix
            val moving = before?.moving.orEmpty()
            if (!e.follow) {
                fixVideo(item, e, VideoFix(before?.mark, before?.area?.plus(area) ?: area, moving), onProgress)
            } else {
                val found = findMoving(item, e, area) ?: throw NotFollowed()
                fixVideo(item, e, VideoFix(before?.mark, before?.area, moving + found), onProgress)
            }
        }
    }

    /**
     * Fills an area of the open image with the AI fill and adds the result as an undo step. Every
     * tool that selects something to erase ends here. [mask] gets the image width and height, runs
     * off the main thread, and returns one entry per pixel, true where the image should be filled.
     * The first time, it offers to download the model, and fills after the person has chosen.
     */
    fun fillMask(tool: String, mask: (Int, Int) -> BooleanArray) {
        if (preferQuickFill) return runFill(tool, mask)
        withModel(AiModel.FILL, quick = { preferQuickFill = true; runFill(tool, mask) }) { runFill(tool, mask) }
    }

    private fun runFill(tool: String, mask: (Int, Int) -> BooleanArray) {
        val e = editor ?: return
        val base = e.current ?: return
        if (e.working) return
        editor = e.copy(working = true, progress = null)
        editorJob = viewModelScope.launch {
            val v = withContext(Dispatchers.Default) {
                heavy.withPermit {
                    runCatching {
                        val filler = aiFill.filler { p ->
                            ensureActive()
                            viewModelScope.launch { editor?.let { if (it.id == e.id && it.working) editor = it.copy(progress = p) } }
                        }
                        val area = mask(base.image.width, base.image.height)
                        val removal = eraser.eraseMask(ImageIo.toRgb(base.image), area, filler)
                        Telemetry.event(Ev.AREA_FILLED, "tool" to tool, "engine" to aiFill.lastEngine.name.lowercase())
                        val bmp = ImageIo.toBitmap(removal.image)
                        val file = ImageIo.writeCache(context, "item${e.id}_v${nextCopy.getAndIncrement()}", bmp)
                        val brushed = Cleaned(file, removal.method, removal.changedPixels, removal.filledPixels, removal.region, removal.filled)
                        Version(bmp, merge(base.cleaned, brushed))
                    }.getOrNull()
                }
            }
            val cur = editor ?: return@launch
            if (v == null) {
                editor = cur.copy(working = false, progress = null)
                snack = Snack.RemoveFailed(item(e.id)?.name ?: "", video = false)
            } else {
                pushVersion(cur, v)
            }
        }
    }

    // Faces

    /** Looks for faces in the current version. Does it once, or again after it failed. */
    fun findFaces() {
        val e = editor ?: return
        val image = e.current?.image ?: return
        if (e.faces != null && !e.facesFailed) return
        val drawn = e.faces.orEmpty()
        editor = e.copy(faces = null, facesFailed = false, facesDownloading = false)
        facesJob?.cancel()
        facesJob = viewModelScope.launch {
            // Another edit or an undo makes the result worthless: it belongs to an older version.
            fun current() = editor?.takeIf { it.current?.image === image && it.faces == null }
            val found = runCatching {
                FaceFinder.prepare(context) { current()?.let { editor = it.copy(facesDownloading = true) } }
                current()?.let { editor = it.copy(facesDownloading = false) }
                withContext(Dispatchers.Default) { heavy.withPermit { FaceFinder.find(image) } }
            }
            // Thrown when this job was cancelled; a download timeout is a failure like any other.
            ensureActive()
            val cur = current() ?: return@launch
            found.exceptionOrNull()?.let {
                Telemetry.recordError(it)
                snack = Snack.Message(R.string.faces_failed)
            }
            editor = cur.copy(
                faces = found.getOrDefault(emptyList()).map { FaceSpot(it) } + drawn,
                facesFailed = found.isFailure, facesDownloading = false,
            )
        }
    }

    /** Turns the face under a tap on or off. A drawn oval goes away instead. */
    fun toggleFace(x: Float, y: Float) {
        val e = editor ?: return
        val faces = e.faces ?: return
        if (e.working) return
        // The smallest one, so a face in front of a larger one can be reached.
        val hit = faces.filter { it.oval.contains(x, y) }.minByOrNull { it.oval.rx * it.oval.ry } ?: return
        editor = e.copy(
            faces = if (hit.drawn) faces - hit else faces.map { if (it === hit) it.copy(on = !it.on) else it },
        )
    }

    /** Adds an oval the person drew over a face that was not found. */
    fun addFace(oval: Oval) {
        val e = editor ?: return
        val faces = e.faces ?: return
        val image = e.current?.image ?: return
        if (e.working || min(oval.rx, oval.ry) < MIN_DRAWN_FACE || oval.bounds(image.width, image.height) == null) return
        editor = e.copy(faces = faces + FaceSpot(oval, drawn = true))
    }

    fun selectAllFaces(on: Boolean) {
        val e = editor ?: return
        if (e.working) return
        editor = e.copy(faces = e.faces?.map { it.copy(on = on) })
    }

    fun blurFaces() {
        val e = editor ?: return
        val base = e.current ?: return
        val on = e.faces.orEmpty().filter { it.on }
        if (on.isEmpty() || e.working) return
        Telemetry.event(Ev.FACES_BLURRED, "count" to on.size, "drawn" to on.count { it.drawn })
        editor = e.copy(working = true)
        editorJob = viewModelScope.launch {
            val v = withContext(Dispatchers.Default) {
                heavy.withPermit {
                    runCatching {
                        val blurred = FaceBlur.blur(ImageIo.toRgb(base.image), on.map { it.oval })
                        val bmp = ImageIo.toBitmap(blurred.image)
                        val file = ImageIo.writeCache(context, "item${e.id}_v${nextCopy.getAndIncrement()}", bmp)
                        val faces = Cleaned(file, Removal.Method.EXACT, 0, 0, Region(0, 0, 0, 0), BooleanArray(0), blurred.regions)
                        Version(bmp, merge(base.cleaned, faces))
                    }.getOrNull()
                }
            }
            val cur = editor ?: return@launch
            if (v == null) {
                editor = cur.copy(working = false)
                snack = Snack.Message(R.string.blur_failed)
            } else {
                pushVersion(cur, v)
            }
        }
    }

    /** A moving mark was not found again in enough frames, so nothing was changed. */
    private class NotFollowed : Exception()

    /** Looks for the marked thing in every frame. Null when it can't be followed. */
    private suspend fun findMoving(item: Item, e: EditorState, area: MarkedArea): MovingArea? {
        editor = editor?.copy(finding = true)
        try {
            val found = MarkFollower.follow(context, item.uri, area, e.versions[0].image, item.durationMs) { p ->
                viewModelScope.launch { editor = editor?.let { if (it.finding) it.copy(progress = p) else it } }
            }
            Telemetry.event(Ev.MARK_FOLLOWED, "found" to ((found?.path?.coverage ?: 0f) * 100).toInt(), "places" to (found?.path?.stops()?.size ?: 0))
            return found?.let { MovingArea(it.area, it.path) }
        } finally {
            editor = editor?.copy(finding = false, progress = 0f)
        }
    }

    // AI model downloads

    /**
     * Runs [ready] when [model] is on the phone. When it is not, a sheet offers the download, and
     * [ready] runs once it is done. [quick] is what to do without the model, or null when there is
     * no other way. Nothing runs when the person closes the sheet.
     */
    fun withModel(model: AiModel, quick: (() -> Unit)? = null, ready: () -> Unit) {
        if (models.files(model) != null) return ready()
        modelReady = ready
        modelQuick = quick
        modelRequest = ModelRequest(model, metered = models.onMeteredNetwork(), hasQuick = quick != null)
    }

    fun downloadModel() {
        val r = modelRequest ?: return
        if (r.state == ModelRequest.State.DOWNLOADING) return
        modelRequest = r.copy(state = ModelRequest.State.DOWNLOADING)
        modelJob = viewModelScope.launch {
            try {
                models.download(r.model) { p ->
                    viewModelScope.launch { modelRequest = modelRequest?.copy(progress = p) }
                }
                Telemetry.event(Ev.MODEL_DOWNLOAD, "model" to r.model.name.lowercase(), "result" to "done")
                preferQuickFill = false
                val ready = modelReady
                closeModelRequest()
                ready()
            } catch (e: IOException) {
                val full = e is ModelStore.NoSpaceException
                Telemetry.event(Ev.MODEL_DOWNLOAD, "model" to r.model.name.lowercase(), "result" to if (full) "no_space" else "failed")
                modelRequest = modelRequest?.copy(state = if (full) ModelRequest.State.NO_SPACE else ModelRequest.State.FAILED)
            } finally {
                modelBytes = models.usedBytes()
            }
        }
    }

    fun useQuickFill() {
        val quick = modelQuick ?: return
        dismissModelRequest()
        quick()
    }

    /** Closes the sheet. A running download stops, and continues from there the next time. */
    fun dismissModelRequest() {
        modelJob?.cancel()
        closeModelRequest()
    }

    private fun closeModelRequest() {
        modelRequest = null
        modelReady = {}
        modelQuick = null
    }

    fun deleteModels() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                aiFill.close()
                objectModels.close()
                models.deleteAll()
            }
            modelBytes = models.usedBytes()
        }
    }

    // Objects

    private var tapJob: Job? = null

    /** Adds the object under the tap to the selection. A tap on a selected object takes it out again. */
    fun tapObject(x: Float, y: Float) {
        val e = editor ?: return
        val img = e.current?.image ?: return
        if (e.working || e.tap != null || x < 0 || y < 0 || x >= img.width || y >= img.height) return
        val hit = e.objects.lastOrNull { it.contains(x.toInt(), y.toInt()) }
        if (hit != null) {
            editor = e.copy(objects = e.objects - hit)
            return
        }
        withModel(AiModel.OBJECTS) { findObject(x, y) }
    }

    private fun findObject(x: Float, y: Float) {
        val e = editor ?: return
        val img = e.current?.image ?: return
        if (e.working || e.tap != null || e.mode != EditMode.OBJECT || x >= img.width || y >= img.height) return
        editor = e.copy(tap = x to y)
        tapJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                heavy.withPermit {
                    runCatching {
                        // The bitmap stands for the picture, so further taps on it are quick.
                        objectModels.pick(img, ImageIo.toRgb(img), x, y).map { it.widened(img.width, img.height) }
                    }
                }
            }
            // The person may have moved on to another version, mode or file meanwhile.
            val cur = editor?.takeIf { it.id == e.id && it.current?.image === img && it.tap != null } ?: return@launch
            result.exceptionOrNull()?.let { Telemetry.recordError(it) }
            val found = result.getOrNull()?.takeIf { it.isNotEmpty() }?.let { PickedObject(it) }
            Telemetry.event(Ev.OBJECT_TAPPED, "found" to (found != null))
            editor = cur.copy(tap = null, objects = if (found != null) cur.objects + found else cur.objects)
            if (found == null) {
                snack = Snack.Message(if (result.isFailure) R.string.object_failed else R.string.object_not_found)
            }
        }
    }

    /** Switches the object tapped last to its next possible area, such as the person instead of the shirt. */
    fun nextArea() {
        val e = editor ?: return
        val last = e.objects.lastOrNull() ?: return
        if (e.working || e.tap != null) return
        editor = e.copy(objects = e.objects.dropLast(1) + last.next())
    }

    fun clearObjects() {
        tapJob?.cancel()
        editor = editor?.copy(objects = emptyList(), tap = null)
    }

    fun eraseObjects() {
        val e = editor ?: return
        if (e.objects.isEmpty() || e.tap != null) return
        Telemetry.event(Ev.OBJECTS_ERASED, "count" to e.objects.size)
        fillMask("object") { w, h ->
            // The next tap is on a changed picture and starts over, so make room for the fill's model.
            objectModels.close()
            BooleanArray(w * h).also { mask -> e.objects.forEach { it.area.paintInto(mask, w) } }
        }
    }

    // Text

    private var textJob: Job? = null

    /** Looks for text in the version on screen. Every line found starts out selected. */
    fun findText() {
        val e = editor ?: return
        val base = e.current ?: return
        textJob?.cancel()
        editor = e.copy(text = TextSearch.Running())
        textJob = viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.Default) {
                    TextFinder.find(context, base.image) {
                        viewModelScope.launch { showText(base, TextSearch.Running(downloading = true)) }
                    }
                }
            }
            val err = result.exceptionOrNull()
            if (err is CancellationException) throw err
            if (err != null && err !is TextFinder.NotReadyException) Telemetry.recordError(err)
            result.onSuccess { Telemetry.event(Ev.TEXT_SEARCHED, "count" to it.size) }
            showText(
                base,
                result.getOrNull()?.let { TextSearch.Found(it, it.indices.toSet()) }
                    ?: TextSearch.Failed(notReady = err is TextFinder.NotReadyException),
            )
        }
    }

    /** Drops an answer about a version that is no longer on screen. */
    private fun showText(base: Version, text: TextSearch) {
        val cur = editor ?: return
        if (cur.current === base && cur.text is TextSearch.Running) editor = cur.copy(text = text)
    }

    fun toggleText(index: Int) {
        val e = editor ?: return
        val t = e.text as? TextSearch.Found ?: return
        if (e.working || index !in t.boxes.indices) return
        editor = e.copy(text = t.copy(selected = if (index in t.selected) t.selected - index else t.selected + index))
    }

    fun selectAllText(all: Boolean) {
        val e = editor ?: return
        val t = e.text as? TextSearch.Found ?: return
        editor = e.copy(text = t.copy(selected = if (all) t.boxes.indices.toSet() else emptySet()))
    }

    fun removeText() {
        val e = editor ?: return
        val base = e.current ?: return
        val t = e.text as? TextSearch.Found ?: return
        if (t.selected.isEmpty()) return
        Telemetry.event(Ev.TEXT_REMOVED, "count" to t.selected.size, "found" to t.boxes.size)
        fillMask("text") { _, _ -> TextMask.of(ImageIo.toRgb(base.image), t.selected.map { t.boxes[it] }) }
    }

    /** Combines an earlier edit with the next one so counts and the changes view stay honest. */
    private fun merge(prev: Cleaned?, next: Cleaned): Cleaned {
        if (prev == null) return next
        val faces = prev.faces + next.faces
        val gone = prev.markRemoved || next.markRemoved
        if (prev.changed == 0) return Cleaned(next.file, next.method, next.changed, next.filled, next.region, next.filledMask, faces, next.fix, gone)
        if (next.changed == 0) return Cleaned(next.file, prev.method, prev.changed, prev.filled, prev.region, prev.filledMask, faces, next.fix, gone)
        val a = prev.region; val b = next.region
        val x0 = min(a.x, b.x); val y0 = min(a.y, b.y)
        val x1 = max(a.right, b.right); val y1 = max(a.bottom, b.bottom)
        val r = Region(x0, y0, x1 - x0, y1 - y0)
        val mask = BooleanArray(r.width * r.height)
        fun paint(src: Region, m: BooleanArray) {
            for (y in 0 until src.height) for (x in 0 until src.width) if (m.getOrElse(y * src.width + x) { false }) {
                mask[(src.y - y0 + y) * r.width + src.x - x0 + x] = true
            }
        }
        paint(a, prev.filledMask); paint(b, next.filledMask)
        val filled = mask.count { it }
        val changed = max(prev.changed + next.changed - overlap(prev, next), filled)
        val method = when {
            filled == 0 -> Removal.Method.EXACT
            filled >= changed -> Removal.Method.ESTIMATED
            else -> Removal.Method.PARTLY_ESTIMATED
        }
        return Cleaned(next.file, method, changed, filled, r, mask, faces, next.fix, gone)
    }

    /** Pixels the brush re-filled that the first removal had already changed. */
    private fun overlap(prev: Cleaned, next: Cleaned): Int {
        val a = prev.region; val b = next.region
        val x0 = max(a.x, b.x); val y0 = max(a.y, b.y)
        val x1 = min(a.right, b.right); val y1 = min(a.bottom, b.bottom)
        if (x1 <= x0 || y1 <= y0) return 0
        var n = 0
        for (y in y0 until y1) for (x in x0 until x1) {
            if (next.filledMask[(y - b.y) * b.width + x - b.x]) n++
        }
        return min(n, prev.changed)
    }

    // Batch ---------------------------------------------------------------------

    val pendingIds: List<Long> get() = items.filter { it.markLeft && !it.keptOriginal }.map { it.id }
    val cleanedIds: List<Long> get() = items.filter { it.cleaned != null }.map { it.id }

    fun startBatch() {
        val ids = pendingIds
        if (ids.isEmpty()) return
        batch = BatchState(ids)
        navigate(Screen.Progress)
        batchJob?.cancel()
        // A batch of one image is over in a second: no notification for that.
        val background = ids.size > 1 || ids.any { item(it)?.kind == Kind.VIDEO }
        val run = if (background) {
            maybeAskNotifications()
            WorkProgress.start(context, WorkProgress.Status(0, ids.size, 0f, item(ids[0])?.name.orEmpty()))
        } else 0L
        var cleanedCount = 0
        batchJob = viewModelScope.launch {
            for ((index, id) in ids.withIndex()) {
                val item = item(id) ?: continue
                val m = item.mark ?: continue
                val d = item.detection
                batch = batch?.copy(current = id, currentProgress = 0f)
                WorkProgress.update(run, WorkProgress.Status(index, ids.size, 0f, item.name))
                // Success holds the cleaned copy, or null when the smear guard kept the original.
                val result = runCatching {
                    if (item.kind == Kind.VIDEO) {
                        removeVideo(item, addMark(item.cleaned, m), VideoIo.posterTimeUs(item.durationMs)) { p ->
                            batch = batch?.copy(currentProgress = p)
                            WorkProgress.update(run, WorkProgress.Status(index, ids.size, p, item.name))
                        }
                    } else withContext(Dispatchers.Default) {
                        heavy.withPermit {
                            // Earlier edits stay: go on from that copy, not from the original.
                            val edited = item.cleaned
                            val bmp = if (edited != null) ImageIo.readCache(edited.file) else ImageIo.decode(context.contentResolver, item.uri)
                            val v = removeImage(item, Version(bmp, edited), d!!)
                            bmp.recycle()
                            v?.image?.recycle()
                            v?.cleaned
                        }
                    }
                }
                result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                val c = result.getOrNull()
                val kept = result.isSuccess && c == null
                if (c != null) {
                    cleanedCount++
                    setCleaned(id, c)
                }
                if (kept) replace(id) { it.copy(keptOriginal = true) }
                batch = batch?.let { b ->
                    when {
                        c != null -> b.copy(finished = b.finished + id)
                        kept -> b.copy(kept = b.kept + id)
                        else -> b.copy(failed = b.failed + id)
                    }
                }
            }
            batch = batch?.copy(current = null, running = false)
            batch?.let { b ->
                Telemetry.event(
                    Ev.BATCH_COMPLETED, "count" to ids.size, "cleaned" to b.finished.size,
                    "kept" to b.kept.size, "failed" to b.failed.size,
                )
            }
            if (screen == Screen.Progress) {
                backStack = backStack.dropLast(1) + Screen.Results
            }
        }
        // The AI fill may have been loaded to mend an earlier erase that touched the mark.
        batchJob?.invokeOnCompletion { viewModelScope.launch(Dispatchers.Default) { aiFill.close() } }
        if (background) batchJob?.invokeOnCompletion { WorkProgress.end(run, cleanedCount) }
    }

    fun stopBatch() {
        batchJob?.cancel()
        batch = batch?.copy(current = null, running = false, stopped = true)
    }

    fun seeResults() {
        backStack = if (screen == Screen.Progress) backStack.dropLast(1) + Screen.Results else backStack + Screen.Results
    }

    fun reviewEach() {
        cleanedIds.firstOrNull()?.let { openEditor(it) }
    }

    // Saving --------------------------------------------------------------------

    fun requestSave(ids: List<Long>) {
        val ready = ids.filter { item(it)?.cleaned != null }
        if (ready.isEmpty()) {
            snack = Snack.Message(R.string.nothing_to_save)
            return
        }
        saveSheet = SaveRequest(ready, format)
    }

    fun dismissSaveSheet() { saveSheet = null }

    fun confirmSave(req: SaveRequest) {
        saveSheet = null
        save(req)
    }

    /** True when exporting [c] needs one of today's free saves. */
    private fun costsASave(c: Cleaned): Boolean = !pro && c.file !in exported

    /** Counts [c] against the free saves the first time it leaves the app. */
    private fun spend(c: Cleaned) {
        if (exported.add(c.file)) countExport()
    }

    private fun countExport() {
        prefs.countSave()
        prefs.totalExports = prefs.totalExports + 1
        refreshQuota()
    }

    fun refreshQuota() {
        savesLeft = prefs.savesLeftToday()
        Telemetry.userProperty(
            "free_saves_left_bucket",
            when {
                savesLeft <= 0 -> "0"
                savesLeft <= 2 -> "1-2"
                else -> "3+"
            },
        )
    }

    /** How many of [ids] would use a free save now. Files already shared or copied are free. */
    fun costOf(ids: List<Long>): Int {
        if (pro) return 0
        return ids.count { id -> item(id)?.cleaned?.let(::costsASave) == true }
    }

    /** Saves one rewarded ad unlocks. */
    val savesPerAd: Int get() = RemoteFlags.rewardedSavesPerAd

    /** Runs a save, share or copy that may have waited on the free-limit sheet. */
    private fun perform(req: SaveRequest) {
        when (req.action) {
            Export.SAVE -> save(req)
            Export.SHARE -> req.ids.firstOrNull()?.let(::share)
            Export.COPY -> req.ids.firstOrNull()?.let(::copy)
            Export.SAVE_WITHOUT_DATA -> req.ids.firstOrNull()?.let(::saveWithoutData)
        }
    }

    private fun save(req: SaveRequest) {
        // Files already shared or copied are free; the rest use today's saves in order.
        var left = prefs.savesLeftToday()
        val startLeft = left
        val onReward = savingOnReward
        savingOnReward = false
        // A save after an ad is part of the batch that hit the limit, so the sheet keeps all of it.
        val batchIds = if (limitBatch.isNotEmpty() && limitBatch.containsAll(req.ids)) limitBatch else req.ids
        val now = ArrayList<Long>()
        val later = ArrayList<Long>()
        for (id in req.ids) {
            val c = item(id)?.cleaned ?: continue
            when {
                !costsASave(c) -> now += id
                left > 0 -> { now += id; left-- }
                else -> later += id
            }
        }
        if (now.isEmpty()) {
            if (later.isNotEmpty()) showFreeLimit(req.copy(ids = later), batchIds)
            return
        }
        viewModelScope.launch {
            var saved = 0
            var lastUri: Uri? = null
            var lastMime: String? = null
            var videos = 0
            val screenPx = screenSize()
            for (id in now) {
                val item = item(id) ?: continue
                val c = item.cleaned ?: continue
                val r = runCatching {
                    withContext(Dispatchers.IO) {
                        if (item.kind == Kind.VIDEO) {
                            val uri = ImageIo.saveVideo(context, c.file, ImageIo.outputName(item.name, naming == NamePref.SUFFIX, "mp4"))
                            item.thumb?.let { addRecent(item, c, uri, "video/mp4", it) }
                            uri
                        } else {
                            val jpeg = when (req.format) {
                                FormatPref.SAME -> item.isJpeg
                                FormatPref.JPEG -> true
                                FormatPref.PNG -> false
                            }
                            val full = ImageIo.readCache(c.file)
                            val bmp = ImageIo.cropTo(full, req.crop, screenPx)
                            try {
                                val mime = if (jpeg) "image/jpeg" else "image/png"
                                val uri = ImageIo.saveImage(context, bmp, ImageIo.outputName(item.name, naming == NamePref.SUFFIX, if (jpeg) "jpg" else "png"), jpeg)
                                addRecent(item, c, uri, mime, bmp)
                                uri
                            } finally {
                                if (bmp !== full) bmp.recycle()
                                full.recycle()
                            }
                        }
                    }
                }
                val uri = r.getOrNull()
                if (uri == null) {
                    val err = r.exceptionOrNull()
                    if (err is CancellationException) throw err
                    val full = err is IOException && err.message?.contains("ENOSPC") == true ||
                        err?.message?.contains("No space", ignoreCase = true) == true
                    Telemetry.event(Ev.SAVE_FAILED, "reason" to if (full) "storage_full" else if (err is IOException) "io" else "other")
                    snack = Snack.SaveFailed(item.name, full, c.file.length(), req.copy(ids = now.drop(now.indexOf(id)) + later))
                    return@launch
                }
                spend(c)
                saved++
                if (item.kind == Kind.VIDEO) videos++
                lastUri = uri
                lastMime = if (item.kind == Kind.VIDEO) "video/mp4" else "image/*"
                replace(id) { it.copy(savedUri = uri) }
                waiting = waiting - id
            }
            if (!hasSaved) { prefs.hasSaved = true; hasSaved = true }
            val folder = when {
                videos == 0 -> ImageIo.IMAGE_DIR
                videos == saved -> ImageIo.VIDEO_DIR
                else -> "${ImageIo.IMAGE_DIR}, ${ImageIo.VIDEO_DIR}"
            }
            snack = Snack.Saved(saved, folder, if (saved == 1) lastUri else null, lastMime)
            Telemetry.event(Ev.SAVE_COMPLETED, "count" to saved, "videos" to videos, "pro" to pro)
            if (later.isNotEmpty()) showFreeLimit(req.copy(ids = later), batchIds)
            else {
                limitBatch = emptyList()
                // A full-screen ad after a batch save, never in the middle of one.
                if (saved > 1 && !pro) askInterstitial = true
                maybeUpsell(usedLastFree = !onReward && startLeft > 0 && prefs.savesLeftToday() == 0, batchSize = batchIds.size)
            }
            maybeAskReview()
        }
    }

    fun retry(req: SaveRequest) {
        snack = null
        perform(req)
    }

    // Hidden photo data ---------------------------------------------------------

    fun openPhotoData(id: Long) {
        Telemetry.event(Ev.HIDDEN_DATA_OPENED)
        navigate(Screen.PhotoData(id))
    }

    /** Takes the location from [uri], the same photo picked again with its location kept. */
    fun readLocationFrom(id: Long, uri: Uri) {
        val item = item(id) ?: return
        viewModelScope.launch {
            val (size, data) = withContext(Dispatchers.IO) {
                ImageIo.fileSize(context.contentResolver, uri) to PhotoDataIo.read(context.contentResolver, uri)
            }
            // Android blanks the location in place, so both reads of one photo have the same size.
            if (size != item.bytes) {
                snack = Snack.Message(R.string.location_other_photo)
            } else if (data.location is PhotoLocation.At) {
                replace(id) { it.copy(photo = data) }
            } else {
                snack = Snack.Message(R.string.location_not_shared)
            }
        }
    }

    /**
     * Saves a copy without location or camera data. With a mark already removed this is a normal
     * save. Without one, the original picture is written as a new file. Uses a free save.
     */
    fun saveWithoutData(id: Long) {
        val item = item(id) ?: return
        savingOnReward = false
        if (item.cleaned != null) return requestSave(listOf(id))
        if (item.kind != Kind.IMAGE || savingWithoutData) return
        val req = SaveRequest(listOf(id), format, Export.SAVE_WITHOUT_DATA)
        val costs = !pro && id !in savedWithoutData
        if (costs && prefs.savesLeftToday() <= 0) return showFreeLimit(req)
        savingWithoutData = true
        viewModelScope.launch {
            try {
                val jpeg = when (req.format) {
                    // HEIC can't be written here, and as PNG a camera photo would be huge.
                    FormatPref.SAME -> item.isJpeg || item.mime == "image/heic" || item.mime == "image/heif"
                    FormatPref.JPEG -> true
                    FormatPref.PNG -> false
                }
                val name = ImageIo.outputName(item.name, naming == NamePref.SUFFIX, if (jpeg) "jpg" else "png")
                val uri = withContext(Dispatchers.IO) {
                    heavy.withPermit {
                        val bmp = ImageIo.decode(context.contentResolver, item.uri)
                        try { ImageIo.saveImage(context, bmp, name, jpeg) } finally { bmp.recycle() }
                    }
                }
                if (savedWithoutData.add(id)) countExport()
                waiting = waiting - id
                limitBatch = emptyList()
                snack = Snack.Saved(1, ImageIo.IMAGE_DIR, uri, "image/*")
                Telemetry.event(Ev.HIDDEN_DATA_SAVED, "location" to item.photo.hasLocation)
                maybeAskReview()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val full = e.message?.let { "ENOSPC" in it || "No space" in it } == true
                Telemetry.event(Ev.SAVE_FAILED, "reason" to if (full) "storage_full" else if (e is IOException) "io" else "other")
                snack = Snack.SaveFailed(item.name, full, item.bytes, req)
            } finally {
                savingWithoutData = false
            }
        }
    }

    // Share and copy ------------------------------------------------------------

    /** Sends the cleaned copy to another app. Uses a free save the first time. */
    fun share(id: Long) {
        val item = item(id) ?: return
        val c = item.cleaned ?: return
        if (costsASave(c) && prefs.savesLeftToday() <= 0) {
            showFreeLimit(SaveRequest(listOf(id), format, Export.SHARE))
            return
        }
        viewModelScope.launch {
            val video = item.kind == Kind.VIDEO
            val uri = runCatching {
                withContext(Dispatchers.IO) {
                    Exporter.stage(context, c.file, ImageIo.outputName(item.name, naming == NamePref.SUFFIX, if (video) "mp4" else "png"))
                }
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                Telemetry.event(Ev.SHARE_FAILED, "reason" to "stage")
                snack = Snack.Message(R.string.share_failed)
                return@launch
            }
            try {
                Exporter.share(context, uri, if (video) "video/mp4" else "image/png")
                spend(c)
                Telemetry.event(Ev.SHARE_COMPLETED, "kind" to if (video) "video" else "image")
                maybeAskReview()
            } catch (_: ActivityNotFoundException) {
                Telemetry.event(Ev.SHARE_FAILED, "reason" to "no_app")
                snack = Snack.Message(R.string.no_app_to_share)
            }
        }
    }

    /** Puts the cleaned image on the clipboard. Uses a free save the first time. */
    fun copy(id: Long) {
        val item = item(id) ?: return
        val c = item.cleaned ?: return
        if (item.kind != Kind.IMAGE) return
        if (costsASave(c) && prefs.savesLeftToday() <= 0) {
            showFreeLimit(SaveRequest(listOf(id), format, Export.COPY))
            return
        }
        viewModelScope.launch {
            val name = ImageIo.outputName(item.name, naming == NamePref.SUFFIX, "png")
            val ok = runCatching {
                val uri = withContext(Dispatchers.IO) { Exporter.stage(context, c.file, name) }
                Exporter.copy(context, uri, name)
            }.onFailure { if (it is CancellationException) throw it }.isSuccess
            if (!ok) {
                Telemetry.event(Ev.COPY_FAILED, "reason" to "error")
                snack = Snack.Message(R.string.copy_failed)
                return@launch
            }
            spend(c)
            Telemetry.event(Ev.COPY_COMPLETED)
            // Android 13 and later show their own confirmation for the clipboard.
            if (Build.VERSION.SDK_INT < 33) snack = Snack.Message(R.string.copied)
            maybeAskReview()
        }
    }

    /** Shares a copy that was saved earlier, from the Recent list. Costs nothing: it was saved. */
    fun shareRecent(entry: RecentEntry) {
        try {
            Exporter.share(context, entry.uri, entry.mime)
        } catch (_: ActivityNotFoundException) {
            snack = Snack.Message(R.string.no_app_to_share)
        }
    }

    // Paste ---------------------------------------------------------------------

    /**
     * Adds the image on the clipboard. It is copied into the app first, because the
     * permission to read another app's clip ends when the clipboard changes.
     */
    fun paste() {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val clip = runCatching { cm.primaryClip }.getOrNull()
        val resolver = context.contentResolver
        val uri = clip?.let { c ->
            (0 until c.itemCount).asSequence().mapNotNull { c.getItemAt(it).uri }
                .firstOrNull { u -> runCatching { resolver.getType(u) }.getOrNull()?.startsWith("image/") == true }
        }
        if (uri == null) {
            Telemetry.event(Ev.PASTE_FAILED, "reason" to "no_image")
            snack = Snack.Message(R.string.paste_nothing)
            return
        }
        viewModelScope.launch {
            val local = runCatching {
                withContext(Dispatchers.IO) {
                    val mime = resolver.getType(uri)
                    val ext = when (mime) {
                        "image/png" -> "png"
                        "image/webp" -> "webp"
                        "image/heic", "image/heif" -> "heic"
                        else -> "jpg"
                    }
                    val shown = ImageIo.displayName(resolver, uri).substringBeforeLast('.').ifBlank { "pasted" }
                    val dir = File(context.cacheDir, Exporter.PASTE_DIR).apply { mkdirs() }
                    // A fresh folder per paste keeps the shown name and never overwrites an earlier paste.
                    val sub = File(dir, System.currentTimeMillis().toString()).apply { mkdirs() }
                    val file = File(sub, Exporter.safeName("$shown.$ext"))
                    resolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
                        ?: error("Clip could not be read")
                    Exporter.uriFor(context, file)
                }
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                Telemetry.event(Ev.PASTE_FAILED, "reason" to "read")
                snack = Snack.Message(R.string.paste_failed)
                return@launch
            }
            add(listOf(local))
        }
    }

    // Recent --------------------------------------------------------------------

    private fun refreshRecent() {
        viewModelScope.launch {
            recent = withContext(Dispatchers.IO) { runCatching { recentStore.pruneMissing() }.getOrDefault(emptyList()) }
        }
    }

    /** Records a saved copy. Runs on the IO thread inside the save. */
    private fun addRecent(item: Item, c: Cleaned, uri: Uri, mime: String, image: Bitmap) {
        runCatching {
            val id = "${System.currentTimeMillis()}_${item.id}"
            val thumb = ImageIo.thumbnail(image, 192)
            val entry = RecentEntry(id, uri, displayNameOf(uri) ?: item.name, mime, c.method, System.currentTimeMillis(), recentStore.newThumbFile(id), c.facesOnly)
            val list = recentStore.add(entry, thumb)
            if (thumb !== image && thumb !== item.thumb) thumb.recycle()
            viewModelScope.launch { recent = list }
        }
    }

    private fun displayNameOf(uri: Uri): String? = runCatching { ImageIo.displayName(context.contentResolver, uri) }.getOrNull()

    fun clearRecent() {
        recent = emptyList()
        viewModelScope.launch(Dispatchers.IO) { recentStore.clear() }
    }

    fun openRecentFailed() {
        snack = Snack.Message(R.string.recent_missing)
        refreshRecent()
    }

    // One-shot UI requests -------------------------------------------------------

    /** From the Quick Settings tile, the widget or a launcher shortcut. */
    fun requestPicker() { pickRequested = true }
    fun pickerShown() { pickRequested = false }

    private fun maybeAskNotifications() {
        if (Build.VERSION.SDK_INT < 33 || prefs.notificationsAsked) return
        val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (granted) return
        prefs.notificationsAsked = true
        askNotifications = true
    }

    fun notificationsAsked() { askNotifications = false }

    /** Asks once for a Play review, after the third copy that left the app. */
    private fun maybeAskReview() {
        if (prefs.reviewAsked || prefs.totalExports < REVIEW_AFTER) return
        prefs.reviewAsked = true
        askReview = true
        // The review card and a full-screen ad never come together.
        askInterstitial = false
    }

    fun reviewShown() { askReview = false }

    /** Width and height of this phone's screen in pixels, for the wallpaper crop. */
    private fun screenSize(): Pair<Int, Int> {
        val wm = context.getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = context.resources.displayMetrics
            m.widthPixels to m.heightPixels
        }
    }

    fun dismissFreeLimit() {
        val req = freeLimit ?: return
        freeLimit = null
        limitBatch = emptyList()
        if (paywallEnabled) logPaywallDismissed(limitSource(req))
        paywallSource = null
    }

    private fun limitSource(req: SaveRequest) = when (req.action) {
        Export.SAVE, Export.SAVE_WITHOUT_DATA -> PaywallSource.SAVE_LIMIT
        Export.SHARE -> PaywallSource.SHARE_LIMIT
        Export.COPY -> PaywallSource.COPY_LIMIT
    }

    private fun showFreeLimit(req: SaveRequest, batchIds: List<Long> = req.ids) {
        val first = freeLimit == null
        freeLimit = req
        limitBatch = batchIds
        waiting = waiting + req.ids
        Telemetry.event(Ev.FREE_LIMIT_SHOWN, "count" to req.ids.size)
        if (paywallEnabled && first) {
            paywallSource = limitSource(req)
            purchaseNote = null
            plan = defaultPlan(); planTouched = false
            Telemetry.event(Ev.PAYWALL_SHOWN, "source" to limitSource(req))
        }
        if (rewardedEnabled) {
            Telemetry.event(Ev.REWARDED_OFFERED, "pending" to req.ids.size, "granted" to min(req.ids.size, savesPerAd))
            if (!rewardedAvailable) Telemetry.event(Ev.REWARDED_NOT_READY, "pending" to req.ids.size)
            // Ask now if no ad is loaded, so the button turns on while the sheet is open.
            Ads.preloadRewarded()
        }
    }

    fun interstitialShown() { askInterstitial = false }

    /** The paywall can be turned off from Remote Config, for example during a store review. */
    val paywallEnabled: Boolean get() = RemoteFlags.paywallEnabled
    val lifetimeEnabled: Boolean get() = RemoteFlags.lifetimeEnabled
    val quotaChipEnabled: Boolean get() = RemoteFlags.quotaChipEnabled

    private fun defaultPlan(): ProPlan = when (RemoteFlags.paywallDefaultPlan) {
        "monthly" -> ProPlan.MONTHLY
        "lifetime" -> if (RemoteFlags.lifetimeEnabled) ProPlan.LIFETIME else ProPlan.YEARLY
        else -> ProPlan.YEARLY
    }

    fun selectPlan(p: ProPlan) {
        if (p == plan && planTouched) return
        plan = p
        planTouched = true
        Telemetry.event(Ev.PLAN_SELECTED, "plan" to p.name.lowercase(), "source" to (paywallSource ?: "unknown"))
    }

    fun openProSheet(source: String) {
        if (pro) return
        proSheet = true
        purchaseNote = null
        paywallSource = source
        plan = defaultPlan(); planTouched = false
        Ads.suppressAppOpen = true
        Telemetry.event(Ev.PAYWALL_SHOWN, "source" to source)
    }

    fun dismissProSheet() {
        if (proSheet) logPaywallDismissed(paywallSource ?: "unknown")
        proSheet = false
        paywallSource = null
        Ads.suppressAppOpen = false
    }

    private fun logPaywallDismissed(source: String) {
        Telemetry.event(Ev.PAYWALL_DISMISSED, "source" to source, "plan_selected" to plan.name.lowercase())
    }

    /** Closes the paywall after a purchase, without a dismissed event. */
    private fun closePaywalls() {
        proSheet = false
        paywallSource = null
        limitBatch = emptyList()
        Ads.suppressAppOpen = false
    }

    /** Google Play confirmed a payment while the paywall still waits for it: go on as after a purchase. */
    private fun onPendingPaid() {
        if (purchaseNote != R.string.purchase_pending) return
        purchaseNote = null
        if (!proSheet && freeLimit == null) return
        closePaywalls()
        snack = Snack.Message(R.string.pro_welcome)
        freeLimit?.let { req -> freeLimit = null; perform(req) }
    }

    /** A soft upsell after the last free save of the day, or after a batch of three or more. */
    private fun maybeUpsell(usedLastFree: Boolean, batchSize: Int) {
        if (pro) return
        val source = when {
            usedLastFree && RemoteFlags.upsellLastFreeSave -> PaywallSource.UPSELL_LAST_FREE
            batchSize >= UPSELL_BATCH_SIZE && RemoteFlags.upsellAfterBatch -> PaywallSource.UPSELL_BATCH
            else -> return
        }
        // Once per kind each time the app runs, so it never nags.
        if (!upsellsShown.add(source)) return
        Telemetry.event(Ev.UPSELL_SHOWN, "source" to source)
        val text = if (source == PaywallSource.UPSELL_LAST_FREE) R.string.upsell_last_free else R.string.upsell_batch
        // After the "Saved" message, so both can be read.
        nextSnack = Snack.Upsell(text, source)
    }

    fun unlockPro(activity: Activity?, plan: ProPlan) {
        val planName = plan.name.lowercase()
        val source = paywallSource ?: "unknown"
        if (!Billing.ready) {
            Telemetry.event(Ev.PURCHASE_NOT_READY, "plan" to planName, "source" to source)
            // Debug builds without a RevenueCat key turn Pro on, so the paid flow can be tried.
            if (BuildConfig.DEBUG) {
                closePaywalls()
                Billing.debugGrant()
                snack = Snack.Message(R.string.debug_pro_on)
                freeLimit?.let { req -> freeLimit = null; perform(req) }
            } else {
                // The paywall hides the buy button in this case, so this is a fallback.
                proSheet = false
                paywallSource = null
                if (freeLimit == null) Ads.suppressAppOpen = false
                snack = Snack.Message(R.string.purchases_not_ready)
            }
            return
        }
        if (activity == null || billingBusy) return
        billingBusy = true
        purchaseNote = null
        Ads.suppressAppOpen = true
        Ads.skipNextAppOpen()
        val price = Billing.priceOf(plan)
        val params = buildList<Pair<String, Any>> {
            add("plan" to planName); add("source" to source)
            if (price != null) { add("price" to price.first); add("currency" to price.second) }
        }.toTypedArray()
        Telemetry.event(Ev.PURCHASE_STARTED, *params)
        viewModelScope.launch {
            val r = Billing.purchase(activity, plan)
            billingBusy = false
            Ads.suppressAppOpen = false
            when (r) {
                Billing.Result.Purchased -> {
                    Telemetry.event(Ev.PURCHASE_COMPLETED, *params)
                    closePaywalls()
                    snack = Snack.Message(R.string.pro_welcome)
                    freeLimit?.let { req -> freeLimit = null; perform(req) }
                }
                Billing.Result.Cancelled -> Telemetry.event(Ev.PURCHASE_CANCELLED, *params)
                Billing.Result.NotAvailable -> {
                    Telemetry.event(Ev.PURCHASE_FAILED, *params, "reason" to "not_available")
                    purchaseNote = R.string.plan_not_available
                    snack = Snack.Message(R.string.plan_not_available)
                }
                Billing.Result.Pending -> {
                    // Pro turns on by itself when Google Play confirms the payment.
                    Telemetry.event(Ev.PURCHASE_PENDING, *params)
                    purchaseNote = R.string.purchase_pending
                    snack = Snack.Message(R.string.purchase_pending)
                }
                is Billing.Result.Failed -> {
                    Telemetry.event(Ev.PURCHASE_FAILED, *params, "reason" to "error")
                    purchaseNote = R.string.purchase_failed
                    snack = Snack.Message(R.string.purchase_failed)
                }
            }
        }
    }

    fun restorePurchase() {
        if (!Billing.ready) {
            if (!pro) Telemetry.event(Ev.PURCHASE_NOT_READY, "source" to "restore")
            snack = Snack.Message(if (pro) R.string.pro_active else R.string.purchases_not_ready)
            return
        }
        if (billingBusy) return
        billingBusy = true
        viewModelScope.launch {
            val found = Billing.restore()
            billingBusy = false
            if (found == null) Telemetry.event(Ev.RESTORE_FAILED)
            else Telemetry.event(Ev.RESTORE_COMPLETED, "found" to found)
            // A restore from the paywall closes it and finishes the save that was waiting.
            if (found == true) {
                closePaywalls()
                freeLimit?.let { req -> freeLimit = null; perform(req) }
            }
            snack = Snack.Message(
                when (found) {
                    true -> R.string.pro_active
                    false -> R.string.restore_none
                    null -> R.string.restore_failed
                },
            )
        }
    }

    /** True when the free-limit sheet can offer a rewarded ad. */
    val rewardedEnabled: Boolean get() = RemoteFlags.rewardedEnabled

    /**
     * True when the watch-ad button can work now. Debug builds without the ad SDK running grant
     * the reward directly, so the flow can be tried without ads.
     */
    val rewardedAvailable: Boolean get() = Ads.rewardedReady.value || (BuildConfig.DEBUG && !Ads.ready.value)

    /**
     * One rewarded ad unlocks up to [savesPerAd] of the waiting files. They save when the ad
     * closes, so the "Saved" message is not hidden behind the ad.
     */
    fun watchAd(activity: Activity?) {
        val req = freeLimit ?: return
        val granted = min(req.ids.size, savesPerAd)
        val grant = {
            prefs.grantBonusSaves(granted)
            refreshQuota()
            Telemetry.event(Ev.REWARDED_EARNED, "granted" to granted)
            freeLimit = null
            savingOnReward = true
            perform(req)
        }
        var earned = false
        if (activity != null && Ads.showRewarded(activity, onReward = { earned = true }, onClosed = { if (earned) grant() })) return
        if (BuildConfig.DEBUG && !Ads.ready.value) {
            // Test builds without the ad SDK: the "Saved" message confirms the grant.
            grant()
        } else {
            Telemetry.event(Ev.REWARDED_NOT_READY, "pending" to req.ids.size)
            snack = Snack.Message(R.string.ad_not_loaded)
        }
    }

    /** Opens the paywall from an upsell snackbar. */
    fun openUpsell(source: String) {
        snack = null
        openProSheet(source)
    }

    fun dismissSnack() {
        snack = nextSnack
        nextSnack = null
    }

    private fun installDaysBucket(): String {
        val first = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime }.getOrNull()
            ?: return "unknown"
        val days = (System.currentTimeMillis() - first) / 86_400_000L
        return when {
            days < 1 -> "0"
            days < 7 -> "1-6"
            days < 30 -> "7-29"
            else -> "30+"
        }
    }

    /** Shows a message when the phone has no app that can open a web page. */
    fun noBrowser() { snack = Snack.Message(R.string.no_browser) }

    // Settings ------------------------------------------------------------------

    fun chooseTheme(m: ThemeMode) { prefs.theme = m; theme = m }
    fun chooseFormat(f: FormatPref) { prefs.format = f; format = f }
    fun chooseNaming(n: NamePref) { prefs.naming = n; naming = n }

    override fun onCleared() {
        if (WorkProgress.onTimeout === workTimeout) WorkProgress.onTimeout = null
        Ads.freeLimitOpen = false
        closeEditor()
    }

    private companion object {
        const val MAX_VERSIONS = 5
        /** The original, the step before and the current one always stay. */
        const val MIN_VERSIONS = 3
        /** Memory for the undo history. A 4096 px image takes 64 MB a step. */
        const val HISTORY_BYTES = 200L * 1024 * 1024
        const val REVIEW_AFTER = 3
        /** Half a side of the smallest drawn oval, in image pixels. Anything less is a slip of the finger. */
        const val MIN_DRAWN_FACE = 4f
        const val UPSELL_BATCH_SIZE = 3
    }
}
