package com.ghghuser.fusenizetxt.ui

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.ghghuser.fusenizetxt.FusenApp
import com.ghghuser.fusenizetxt.R
import com.ghghuser.fusenizetxt.data.Drafts
import com.ghghuser.fusenizetxt.data.Failure
import com.ghghuser.fusenizetxt.data.FileMeta
import com.ghghuser.fusenizetxt.data.History
import com.ghghuser.fusenizetxt.data.MemoRepo
import com.ghghuser.fusenizetxt.data.Store
import com.ghghuser.fusenizetxt.data.WidgetStyle
import com.ghghuser.fusenizetxt.data.rgbToArgb
import com.ghghuser.fusenizetxt.data.contrastTextRgb
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** 元に戻す/やり直し。短時間の連続入力はひとまとめにする */
class UndoManager {
    private val undoStack = ArrayList<String>()
    private val redoStack = ArrayList<String>()
    private var lastTime = 0L
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    fun onChange(old: String, new: String) {
        if (old == new) return
        val now = System.currentTimeMillis()
        if (undoStack.isEmpty() || now - lastTime > 800 || abs(new.length - old.length) > 20) {
            undoStack.add(old)
            if (undoStack.size > 300) undoStack.removeAt(0)
        }
        lastTime = now
        redoStack.clear()
        refresh()
    }

    fun undo(current: String): String? {
        if (undoStack.isEmpty()) return null
        redoStack.add(current)
        val r = undoStack.removeAt(undoStack.size - 1)
        lastTime = 0L
        refresh()
        return r
    }

    fun redo(current: String): String? {
        if (redoStack.isEmpty()) return null
        undoStack.add(current)
        val r = redoStack.removeAt(redoStack.size - 1)
        lastTime = 0L
        refresh()
        return r
    }

    private fun refresh() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
    }
}

private enum class Dlg { NONE, DELETE, CLEAR, RENAME, HISTORY, REMIND, BRIGHT, COLORS, AUTONAME }

private data class HistItem(val v: History.Version, val preview: String)

/**
 * 透明ダイアログ風の編集画面。
 * ウィジェットから開いた場合は widgetId、アプリの一覧から開いた場合は EXTRA_URI を使う。
 */
class EditActivity : ComponentActivity() {
    companion object {
        const val EXTRA_URI = "fusen_uri"
        const val EXTRA_PAGE = "fusen_page"
        const val EXTRA_NAV = "fusen_nav" // 一覧の並び（左右スワイプで前後のメモへ移る用）
        const val EXTRA_NAV_IDX = "fusen_nav_idx"
        const val EXTRA_KB = "fusen_kb" // 前のメモでキーボードが開いていたか
        const val EXTRA_LINE = "fusen_line" // ウィジェットでタップした行（0始まり）。その行の先頭から開く
        const val EXTRA_NEW = "fusen_new" // 一覧の＋で作ったばかりのメモ（空のまま閉じたら削除する）
        private const val FORCE_RESAVE = "\u0000"
    }

    private lateinit var store: Store
    private var isNewMemo = false
    private var nav: List<String> = emptyList()
    private var navIdx = 0
    private var switching = false
    private var wantKb = true
    private var exactWarn by mutableStateOf(false)
    private var remTick by mutableStateOf(0)
    private var suppressIme by mutableStateOf(false) // 開いた直後の位置合わせ中だけ、キーボードの表示要求を止める
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private val uriRef = AtomicReference<Uri?>(null)

    private var manualName by mutableStateOf(false)
    private var loaded by mutableStateOf(false)
    private var deleted = false
    private var lastSaved = ""
    private var text by mutableStateOf(TextFieldValue(""))
    private var style by mutableStateOf(WidgetStyle())
    private var fileName by mutableStateOf("")
    /** 手動改名で既存と同名になる場合の確認待ち（null=なし） */
    private var dupRenameBase by mutableStateOf<String?>(null)
    private var keepOn by mutableStateOf(false)
    private var charsetName by mutableStateOf("UTF-8")
    private var pendingEnc by mutableStateOf<ByteArray?>(null)
    private var page = 0
    private var pageCount by mutableStateOf(1)
    private var pageBg by mutableStateOf<Int?>(null)
    private var histItems by mutableStateOf<List<HistItem>?>(null)
    private var histPick by mutableStateOf<HistItem?>(null)
    private val histFmt = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault())
    private val undoMgr = UndoManager()

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            saveNow()
        }
    }
    private var receiverRegistered = false

    private val widgetMode get() = widgetId != AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        store = Store(this)
        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val extraUri = intent.getStringExtra(EXTRA_URI)
        isNewMemo = intent.getBooleanExtra(EXTRA_NEW, false)
        // タスク一覧（最近使ったアプリ）のサムネイルにメモの内容が写らないようにする
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        wantKb = intent.getBooleanExtra(EXTRA_KB, !store.tapToShowCursor)
        suppressIme = !wantKb
        if (intent.hasExtra(EXTRA_KB) || store.tapToShowCursor) {
            // スワイプ移動時: キーボードは開閉状態を引き継ぐ（閉じていたら一瞬出ないように、開いていたら早めに出す）
            window.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    (if (wantKb) WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE else WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            )
        }
        nav = intent.getStringArrayListExtra(EXTRA_NAV) ?: emptyList()
        navIdx = intent.getIntExtra(EXTRA_NAV_IDX, 0).coerceIn(0, maxOf(0, nav.size - 1))

        if (widgetMode) {
            val cfg = store.getConfig(widgetId)
            // ウィジェットのタップ先が古いまま残ることがあるため、実際に表示中のページ（切替タブで更新される）を使う
            page = cfg.cur
            style = cfg.style
            pageCount = cfg.pages.size
            pageBg = cfg.pages[page].bgColor
            manualName = cfg.pages[page].manualName || (cfg.pages[page].fileUri?.let { store.isManual(it) } ?: false)
            val u = cfg.pages[page].fileUri
            if (u == null) {
                startActivity(
                    Intent(this, ConfigActivity::class.java)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                        .putExtra(EXTRA_PAGE, page)
                )
                finish()
                return
            }
            uriRef.set(Uri.parse(u))
        } else if (extraUri != null) {
            uriRef.set(Uri.parse(extraUri))
        } else {
            finish()
            return
        }

        loadContent()
        setContent { FusenTheme { EditScreen() } }
    }

    private fun loadContent() {
        val u = uriRef.get() ?: return
        lifecycleScope.launch {
            val ctx = applicationContext
            val loadedData = withContext(Dispatchers.IO) {
                val r = MemoRepo.readText(ctx, u)
                val name = MemoRepo.displayName(ctx, u) ?: ""
                val mod = MemoRepo.lastModified(ctx, u)
                val draft = Drafts.read(ctx, u)
                Triple(r, name, Pair(mod, draft))
            }
            val (result, name, md) = loadedData
            val content = result.getOrNull()?.text
            if (content == null) {
                val ex = result.exceptionOrNull()
                if (ex is MemoRepo.EncodingException) {
                    // UTF-8以外: どう開くか尋ねる（確認が済むまで何も書き込まない）
                    fileName = name
                    pendingEnc = ex.bytes
                    return@launch
                }
                val msg = result.exceptionOrNull()?.message ?: "開くことに失敗"
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                if (widgetMode && !MemoRepo.exists(ctx, u)) {
                    startActivity(
                        Intent(this@EditActivity, ConfigActivity::class.java)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                            .putExtra(EXTRA_PAGE, page)
                    )
                }
                finish()
                return@launch
            }
            fileName = name
            if (!widgetMode) manualName = store.isManual(u.toString()) || !MemoRepo.hasNumberPrefix(name)
            else if (store.isManual(u.toString())) manualName = true
            result.getOrNull()?.let { ft ->
                withContext(Dispatchers.IO) {
                    val m = store.meta(u.toString())
                    if (m.crlf != ft.crlf) store.setMeta(u.toString(), m.copy(crlf = ft.crlf))
                    History.add(applicationContext, u, ft.text) // 開いた時点の内容も履歴に残す
                }
            }
            charsetName = store.meta(u.toString()).charset
            lastSaved = content
            val (mod, draft) = md
            var shown = content
            if (draft != null && draft.text != content && draft.time > mod) {
                shown = draft.text
                Toast.makeText(ctx, "未保存だった内容を復元", Toast.LENGTH_LONG).show()
            }
            // ウィジェットでタップした行があれば、その行の先頭にカーソルを置く（なければ末尾）
            val tapLine = if (widgetMode) intent.getIntExtra(EXTRA_LINE, -1) else -1
            var caret = shown.length
            if (tapLine >= 0) {
                var off = 0
                var n = 0
                while (n < tapLine) {
                    val nl = shown.indexOf('\n', off)
                    if (nl < 0) { off = shown.length; break }
                    off = nl + 1
                    n++
                }
                caret = off.coerceIn(0, shown.length)
            }
            text = TextFieldValue(shown, TextRange(caret))
            store.addRecent(u.toString())
            loaded = true
        }
    }

    private val notifPermission = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(this, "通知が未許可のため、リマインダーは表示されない（端末の設定で許可可能）", Toast.LENGTH_LONG).show()
    }

    /** 左右スワイプ: delta=-1 で一覧の上のメモ、+1 で下のメモ */
    private fun goNeighbor(delta: Int) {
        if (switching || !loaded) return
        if (widgetMode) {
            goPage(delta)
            return
        }
        val ni = navIdx + delta
        if (ni !in nav.indices) {
            Toast.makeText(this, if (delta < 0) "一覧の先頭" else "一覧の末尾", Toast.LENGTH_SHORT).show()
            return
        }
        switching = true
        val kbOpen = androidx.core.view.ViewCompat.getRootWindowInsets(window.decorView)
            ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
        saveNow()
        FusenApp.scope.launch {
            FusenApp.saveMutex.withLock { }
            withContext(Dispatchers.Main) {
                val list = ArrayList(nav)
                uriRef.get()?.let { list[navIdx] = it.toString() } // 保存で名前が変わっていても追従する
                startActivity(
                    Intent(this@EditActivity, EditActivity::class.java)
                        .putExtra(EXTRA_URI, list[ni])
                        .putStringArrayListExtra(EXTRA_NAV, list)
                        .putExtra(EXTRA_NAV_IDX, ni)
                        .putExtra(EXTRA_KB, kbOpen)
                )
                finish()
                // 右スワイプ（前のメモ）は左から、左スワイプ（次のメモ）は右からスライドして入れ替わる
                @Suppress("DEPRECATION")
                if (delta < 0) overridePendingTransition(R.anim.slide_in_from_left, R.anim.slide_out_to_right)
                else overridePendingTransition(R.anim.slide_in_from_right, R.anim.slide_out_to_left)
            }
        }
    }

    /** ウィジェットの編集画面: 左右スワイプで前後のタブへ（端で止まる。メモ未設定のタブは選択画面を開く） */
    private fun goPage(delta: Int) {
        val cfg = store.getConfig(widgetId)
        val to = page + delta
        if (to !in cfg.pages.indices) {
            Toast.makeText(this, if (delta < 0) "最初のタブ" else "最後のタブ", Toast.LENGTH_SHORT).show()
            return
        }
        switching = true
        val kbOpen = androidx.core.view.ViewCompat.getRootWindowInsets(window.decorView)
            ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
        saveNow()
        val unset = cfg.pages[to].fileUri == null
        FusenApp.scope.launch {
            FusenApp.saveMutex.withLock { }
            // ウィジェット側のタブ表示も移動先に合わせる
            store.updateConfig(widgetId) { it.copy(current = to.coerceIn(0, it.pages.size - 1)) }
            withContext(Dispatchers.Main) {
                val next = if (unset) Intent(this@EditActivity, ConfigActivity::class.java) else Intent(this@EditActivity, EditActivity::class.java).putExtra(EXTRA_KB, kbOpen)
                startActivity(
                    next.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId).putExtra(EXTRA_PAGE, to)
                )
                finish()
                @Suppress("DEPRECATION")
                if (delta < 0) overridePendingTransition(R.anim.slide_in_from_left, R.anim.slide_out_to_right)
                else overridePendingTransition(R.anim.slide_in_from_right, R.anim.slide_out_to_left)
            }
            try {
                FusenApp.refreshWidgets(applicationContext)
            } catch (_: Exception) {
            }
        }
    }

    override fun onResume() {
        super.onResume()
        com.ghghuser.fusenizetxt.data.Brightness.apply(this)
    }

    private fun setReminder(at: Long, repeat: Int) {
        val u = uriRef.get() ?: return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        com.ghghuser.fusenizetxt.data.Reminders.set(applicationContext, u.toString(), com.ghghuser.fusenizetxt.data.Reminder(at, repeat))
        remTick++
        Toast.makeText(this, "リマインダーを設定", Toast.LENGTH_SHORT).show()
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val am = getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager
            if (!am.canScheduleExactAlarms()) exactWarn = true
        }
    }

    private fun clearReminder() {
        val u = uriRef.get() ?: return
        com.ghghuser.fusenizetxt.data.Reminders.clear(applicationContext, u.toString())
        remTick++
        Toast.makeText(this, "リマインダーを解除", Toast.LENGTH_SHORT).show()
    }

    override fun onStart() {
        super.onStart()
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                this, screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
    }

    override fun onStop() {
        saveNow()
        if (receiverRegistered) {
            try {
                unregisterReceiver(screenOffReceiver)
            } catch (e: Exception) {
            }
            receiverRegistered = false
        }
        super.onStop()
    }

    // ---------- 保存 ----------

    private fun saveNow() {
        if (!loaded || deleted) return
        val t = text.text
        if (t == lastSaved) return
        lastSaved = t
        val ctx = applicationContext
        val wid = widgetId
        val pg = page
        val man = manualName
        FusenApp.scope.launch {
            FusenApp.saveMutex.withLock {
                val u = uriRef.get() ?: return@withLock
                val outcome = MemoRepo.save(ctx, u, t, man)
                val res = outcome.saved
                if (res == null) {
                    // 失敗: 次回また保存を試みる。下書きは残す。
                    lastSaved = FORCE_RESAVE
                    Drafts.write(ctx, u, t)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            ctx,
                            if (outcome.encodeError) "この文字コードで表せない文字があり保存不可（メニューの「UTF-8に変換して保存」を利用。内容は端末内に退避済み）"
                            else "保存に失敗" + Failure.suffix() + "（内容は端末内に退避済み）",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                } else {
                    uriRef.set(res.uri)
                    Drafts.delete(ctx, u)
                    Drafts.delete(ctx, res.uri)
                    History.add(ctx, res.uri, t)
                    if (wid != AppWidgetManager.INVALID_APPWIDGET_ID) {
                        Store(ctx).updateConfig(wid) { it.updatePage(pg) { p -> p.copy(cachedText = t.take(4000)) } }
                    }
                    withContext(Dispatchers.Main) { fileName = res.name }
                    try {
                        FusenApp.refreshWidgets(ctx)
                    } catch (e: Exception) {
                    }
                }
            }
        }
    }

    private fun closeAndSave() {
        // 新規作成したのに何も入力せず、名前も変えていないなら、空のファイルは残さず削除する
        if (isNewMemo && loaded && !deleted && text.text.isBlank() && !manualName && widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            deleteMemo()
            return
        }
        saveNow()
        finish()
    }

    // ---------- 共有 ----------

    private fun shareText() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, fileName.removeSuffix(".txt").removeSuffix(".TXT"))
            .putExtra(Intent.EXTRA_TEXT, text.text)
        startActivity(Intent.createChooser(send, "共有先を選ぶ"))
    }

    private fun shareFile() {
        val t = text.text
        val name = fileName.ifEmpty { "memo.txt" }
        lifecycleScope.launch {
            val uri = withContext(Dispatchers.IO) {
                try {
                    val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    val f = java.io.File(dir, name.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
                    f.writeText(t, Charsets.UTF_8)
                    androidx.core.content.FileProvider.getUriForFile(this@EditActivity, "$packageName.fileprovider", f)
                } catch (e: Exception) {
                    null
                }
            }
            if (uri == null) {
                Toast.makeText(this@EditActivity, "共有用ファイルの作成に失敗", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "共有先を選ぶ（txtファイル・UTF-8）"))
        }
    }

    private fun renameManually(base: String, confirmedDup: Boolean = false) {
        saveNow()
        val ctx = applicationContext
        val wid = widgetId
        val pg = page
        FusenApp.scope.launch {
            FusenApp.saveMutex.withLock {
                val u = uriRef.get() ?: return@withLock
                if (!confirmedDup && MemoRepo.renameWouldConflict(ctx, u, base)) {
                    withContext(Dispatchers.Main) { dupRenameBase = base }
                    return@withLock
                }
                val r = MemoRepo.renameTo(ctx, u, base)
                if (r == null) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(ctx, "ファイル名の変更に失敗" + Failure.suffix(), Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Drafts.delete(ctx, u)
                    uriRef.set(r.uri)
                    Store(ctx).setManual(r.uri.toString(), true)
                    if (wid != AppWidgetManager.INVALID_APPWIDGET_ID) {
                        Store(ctx).updateConfig(wid) { it.updatePage(pg) { p -> p.copy(manualName = true) } }
                    }
                    withContext(Dispatchers.Main) {
                        fileName = r.name
                        manualName = true
                    }
                    try {
                        FusenApp.refreshWidgets(ctx)
                    } catch (e: Exception) {
                    }
                }
            }
        }
    }

    /** 先頭行から付けた名前に戻す。番号のない名前でも、その場で付け直す */
    private fun backToAutoName() {
        val ctx = applicationContext
        val wid = widgetId
        val pg = page
        val t = text.text
        saveNow()
        FusenApp.scope.launch {
            FusenApp.saveMutex.withLock {
                val u = uriRef.get() ?: return@withLock
                val r = MemoRepo.autoRename(ctx, u, t)
                if (r == null) {
                    withContext(Dispatchers.Main) { Toast.makeText(ctx, "ファイル名の変更に失敗" + Failure.suffix(), Toast.LENGTH_SHORT).show() }
                    return@withLock
                }
                uriRef.set(r.uri)
                val st = Store(ctx)
                st.setManual(r.uri.toString(), false)
                if (wid != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    st.updateConfig(wid) { it.updatePage(pg) { p -> p.copy(manualName = false) } }
                }
                withContext(Dispatchers.Main) {
                    fileName = r.name
                    manualName = false
                    Toast.makeText(ctx, "ファイル名を「" + r.name.removeSuffix(".txt") + "」に変更（以降は先頭行から自動で付与）", Toast.LENGTH_LONG).show()
                }
                try {
                    FusenApp.refreshWidgets(ctx)
                } catch (e: Exception) {
                }
            }
        }
    }

    private fun deleteMemo() {
        if (deleted) return
        deleted = true
        val ctx = applicationContext
        FusenApp.scope.launch {
            FusenApp.saveMutex.withLock {
                val u = uriRef.get()
                if (u != null) {
                    val ok = MemoRepo.delete(ctx, u)
                    if (ok) {
                        Drafts.delete(ctx, u)
                        Store(ctx).removeUri(u.toString())
                    } else {
                        deleted = false
                        withContext(Dispatchers.Main) {
                            Toast.makeText(ctx, "削除に失敗" + Failure.suffix(), Toast.LENGTH_SHORT).show()
                        }
                        return@withLock
                    }
                }
                try {
                    FusenApp.refreshWidgets(ctx)
                } catch (e: Exception) {
                }
                withContext(Dispatchers.Main) { finish() }
            }
        }
    }

    // ---------- 編集操作 ----------

    private fun applyText(nv: TextFieldValue) {
        if (nv.text != text.text) undoMgr.onChange(text.text, nv.text)
        text = nv
    }

    private fun doUndo() {
        undoMgr.undo(text.text)?.let { text = TextFieldValue(it, TextRange(it.length)) }
    }

    private fun doRedo() {
        undoMgr.redo(text.text)?.let { text = TextFieldValue(it, TextRange(it.length)) }
    }

    /** カーソル行の ☐/☑ を切り替える（なければ先頭に ☐ を付ける） */
    private fun toggleCheckbox() {
        val s = text.text
        val cur = text.selection.min.coerceIn(0, s.length)
        val ls = (if (cur == 0) -1 else s.lastIndexOf('\n', cur - 1)) + 1
        val leRaw = s.indexOf('\n', ls)
        val le = if (leRaw < 0) s.length else leRaw
        val line = s.substring(ls, le)
        val newLine: String
        var delta = 0
        when {
            line.startsWith("☐") -> newLine = "☑" + line.drop(1)
            line.startsWith("☑") -> {
                // 3段目: チェックボックスを削除する
                val rest = line.drop(1)
                newLine = if (rest.startsWith(" ")) rest.drop(1) else rest
                delta = newLine.length - line.length
            }
            else -> {
                newLine = "☐ $line"
                delta = 2
            }
        }
        val nt = s.substring(0, ls) + newLine + s.substring(le)
        applyText(TextFieldValue(nt, TextRange((cur + delta).coerceIn(ls, nt.length))))
    }

    /** タップ後のカーソルが行頭の ☐/☑ の位置なら、チェックとオフを切り替える */
    private fun tapToggleCheckbox() {
        val v = text
        if (!v.selection.collapsed) return
        val s = v.text
        val cur = v.selection.start.coerceIn(0, s.length)
        val ls = (if (cur == 0) -1 else s.lastIndexOf('\n', cur - 1)) + 1
        if (ls >= s.length || cur > ls + 1) return
        val mark = s[ls]
        if (mark != '☐' && mark != '☑') return
        val nt = s.substring(0, ls) + (if (mark == '☐') '☑' else '☐') + s.substring(ls + 1)
        applyText(TextFieldValue(nt, v.selection))
    }

    private fun applyKeepOn(on: Boolean) {
        keepOn = on
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** このページで実際に使う見た目（ページ別の背景色を反映） */
    private fun shownStyle(): WidgetStyle = style.copy(bgColor = pageBg ?: style.bgColor)

    // ---------- 履歴 ----------

    private fun openHistory() {
        val u = uriRef.get() ?: return
        histItems = null
        histPick = null
        lifecycleScope.launch {
            val ctx = applicationContext
            histItems = withContext(Dispatchers.IO) {
                History.list(ctx, u).map { v ->
                    HistItem(v, (History.read(v) ?: "").lineSequence().firstOrNull()?.trim()?.take(40) ?: "")
                }
            }
        }
    }

    private fun restoreVersion(item: HistItem) {
        val u = uriRef.get() ?: return
        val cur = text.text
        val ctx = applicationContext
        lifecycleScope.launch {
            val t = withContext(Dispatchers.IO) {
                History.add(ctx, u, cur, force = true) // 戻す前の内容も履歴に残す
                History.read(item.v)
            }
            if (t == null) Toast.makeText(ctx, "この版の読み込みに失敗", Toast.LENGTH_SHORT).show()
            else applyText(TextFieldValue(t, TextRange(t.length)))
        }
    }

    // ---------- 文字コード ----------

    /** 元の文字コードのまま開く（ファイルは変更しない。保存時も同じ文字コードで書く） */
    private fun encOpenAs(cs: String) {
        val b = pendingEnc ?: return
        val u = uriRef.get() ?: return
        store.setMeta(u.toString(), FileMeta(cs, MemoRepo.hasCrlf(b, cs)))
        pendingEnc = null
        loadContent()
    }

    /** 元のバイト列を端末内にバックアップしてから、UTF-8で書き直して開く */
    private fun encConvert(cs: String) {
        val b = pendingEnc ?: return
        val u = uriRef.get() ?: return
        val ctx = applicationContext
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                val t = MemoRepo.tryDecode(b, cs) ?: return@withContext false
                FusenApp.saveMutex.withLock { MemoRepo.convertToUtf8(ctx, u, t, MemoRepo.hasCrlf(b, cs)) }
            }
            if (ok) {
                pendingEnc = null
                loadContent()
            } else {
                Toast.makeText(ctx, "UTF-8への変換に失敗", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** 開いている非UTF-8のメモを、現在の内容でUTF-8に変換して保存する */
    private fun convertCurrent() {
        val u = uriRef.get() ?: return
        val t = text.text
        val ctx = applicationContext
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                FusenApp.saveMutex.withLock {
                    MemoRepo.convertToUtf8(ctx, u, t, store.meta(u.toString()).crlf)
                }
            }
            if (ok) {
                charsetName = "UTF-8"
                lastSaved = t
                Drafts.delete(ctx, u)
                Toast.makeText(ctx, "UTF-8に変換（元のファイルは端末内にバックアップ済み）", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(ctx, "UTF-8への変換に失敗", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---------- UI ----------

    @Composable
    private fun EditScreen() {
        var showSettings by remember { mutableStateOf(false) }
        var lineNumbers by remember { mutableStateOf(if (widgetMode) store.lineNumbersWidget else store.lineNumbers) }
        var tl by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
        val kb = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        val fm = androidx.compose.ui.platform.LocalFocusManager.current
        var menuOpen by remember { mutableStateOf(false) }
        var dlg by remember { mutableStateOf(Dlg.NONE) }
        var renameText by remember { mutableStateOf("") }
        var remAt by remember { mutableStateOf(0L) }
        var remRepeat by remember { mutableStateOf(0) }
        var remExists by remember { mutableStateOf(false) }
        val remNow = remember(remTick, fileName) { uriRef.get()?.let { com.ghghuser.fusenizetxt.data.Reminders.get(applicationContext, it.toString()) } }
        val openRemind = {
            val cur = uriRef.get()?.let { com.ghghuser.fusenizetxt.data.Reminders.get(applicationContext, it.toString()) }
            remAt = cur?.time?.takeIf { it > System.currentTimeMillis() } ?: (System.currentTimeMillis() / 3600000 + 1) * 3600000
            remRepeat = cur?.repeat ?: 0
            remExists = cur != null
            dlg = Dlg.REMIND
        }
        val focus = remember { FocusRequester() }
        val scrollState = rememberScrollState() // 本文の外側スクロール（行番号あり・なし共通）
        val cs = MaterialTheme.colorScheme

        var appBgSel by remember { mutableStateOf(store.editorBgColor) }
        var appFgSel by remember { mutableStateOf(store.editorTextColor) }
        val appEd = appBgSel ?: store.listBgColor
        val editorBg = if (widgetMode) Color(rgbToArgb(shownStyle().bgColor)) else appEd?.let { Color(rgbToArgb(it)) } ?: cs.surfaceVariant
        // 設定・ツールバー部分の色は入力欄に近い色で、少し濃いめにする
        val panelBg = androidx.compose.ui.graphics.lerp(editorBg, Color.Black, 0.09f)
        val panelDark = panelBg.luminance() < 0.5f
        val panelFg = if (panelDark) Color(0xFFF2F2F2) else Color(0xFF212121)
        val panelScheme = tintedScheme(panelBg)
        val editorFg = if (widgetMode) Color(rgbToArgb(shownStyle().effectiveTextRgb())) else if (appFgSel != null) Color(rgbToArgb(appFgSel!!)) else if (appEd != null) Color(rgbToArgb(contrastTextRgb(appEd))) else cs.onSurfaceVariant

        val navEnabled = (if (widgetMode) pageCount > 1 else nav.size > 1) && !showSettings
        LaunchedEffect(loaded) {
            if (loaded && wantKb) {
                delay(150)
                try {
                    focus.requestFocus()
                } catch (e: Exception) {
                }
            } else if (loaded) {
                // カーソルを出さずに開く場合も、末尾（カーソル位置）が見える位置にそろえる
                delay(150)
                try {
                    focus.requestFocus()
                    delay(80)
                    kb?.hide()
                    fm.clearFocus()
                } catch (e: Exception) {
                }
                suppressIme = false
            }
        }
        // 入力欄は常に外側のスクロール(scrollState)に載せている。
        // カーソルが見える範囲に入っていなければ、カーソルは動かさず、外側のスクロール位置だけを直接合わせる
        val imeInsets = WindowInsets.ime
        val imeDensity = androidx.compose.ui.platform.LocalDensity.current
        val ensureCursorVisible: suspend () -> Unit = ensure@{
            val lay = tl ?: return@ensure
            val sel = text.selection
            val vp = scrollState.viewportSize
            if (vp <= 0 || !sel.collapsed || text.text.isEmpty()) return@ensure
            val r = lay.getCursorRect(sel.end.coerceIn(0, lay.layoutInput.text.length))
            val margin = with(imeDensity) { 8.dp.toPx() }.toInt()
            val cur = scrollState.value
            val top = r.top.toInt()
            val bottom = r.bottom.toInt()
            if (bottom + margin > cur + vp) {
                scrollState.scrollTo((bottom + margin - vp).coerceAtLeast(0))
            } else if (top - margin < cur) {
                scrollState.scrollTo((top - margin).coerceAtLeast(0))
            }
        }
        // 開いた直後: 文字の配置が決まったら、カーソル（ウィジェットの行タップ位置、なければ末尾）が見える位置にそろえる
        LaunchedEffect(loaded) {
            if (!loaded) return@LaunchedEffect
            snapshotFlow { tl }.filterNotNull().first()
            delay(200)
            ensureCursorVisible()
        }
        // キーボードが出て枠が縮んだあと
        LaunchedEffect(loaded) {
            snapshotFlow { imeInsets.getBottom(imeDensity) to scrollState.viewportSize }.collectLatest { st: Pair<Int, Int> ->
                if (st.first <= 0 || !loaded) return@collectLatest
                delay(200) // キーボードの出現アニメーションが落ち着くのを待つ
                ensureCursorVisible()
            }
        }
        // 下書きの自動退避（保存前にプロセスが落ちても復元できるように）
        LaunchedEffect(text.text, loaded) {
            if (loaded && text.text != lastSaved) {
                delay(800)
                val u = uriRef.get()
                if (u != null && !deleted) {
                    withContext(Dispatchers.IO) { Drafts.write(applicationContext, u, text.text) }
                }
            }
        }
        // 見た目設定は即ウィジェットへ反映
        LaunchedEffect(style, pageBg, pageCount, loaded) {
            if (loaded && widgetMode && !deleted) {
                val pg = page
                val bgc = pageBg
                store.updateConfig(widgetId) {
                    it.copy(style = style).withPageCount(pageCount).updatePage(pg) { p -> p.copy(bgColor = bgc) }
                }
                delay(200)
                try {
                    FusenApp.refreshWidgets(applicationContext)
                } catch (e: Exception) {
                }
            }
        }

        // 設定を開いている間はキーボードを出さない（閉じたら入力欄へ戻る）
        LaunchedEffect(showSettings) {
            if (showSettings) {
                fm.clearFocus()
                kb?.hide()
            } else if (loaded && wantKb) {
                delay(100)
                try {
                    focus.requestFocus()
                } catch (e: Exception) {
                }
            }
        }

        // 設定が開いていれば、戻る操作でまず設定を閉じる
        BackHandler {
            if (showSettings) showSettings = false else closeAndSave()
        }

        Box(
            Modifier.fillMaxSize()
                .background(
                    // 枠外の透明な背景: 入力欄の背景色と同じ色合いで暗めにした色（透明度は従来どおり。アプリ=一覧の透過度、ウィジェット=0.34）
                    androidx.compose.ui.graphics.lerp(editorBg, Color.Black, 0.5f)
                        .copy(alpha = if (widgetMode) 0.34f else store.listBgAlpha / 255f)
                )
                .systemBarsPadding()
                .imePadding()
                // clickable だと Enter キーのイベントが「タップ」扱いで閉じてしまうため、ポインタ入力のみで判定する
                .pointerInput(Unit) { detectTapGestures { closeAndSave() } },
            contentAlignment = Alignment.Center,
        ) {
            MaterialTheme(colorScheme = panelScheme) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = panelBg,
                contentColor = panelFg,
                modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.90f)
                    .pointerInput(navEnabled) {
                        if (!navEnabled) return@pointerInput
                        // 左右のはやいスワイプで前後のメモへ（子の操作は妨げない）
                        awaitPointerEventScope {
                            while (true) {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                var last = down.position
                                var lastT = down.uptimeMillis
                                var released = false
                                while (true) {
                                    val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    last = ch.position
                                    lastT = ch.uptimeMillis
                                    if (!ch.pressed) {
                                        released = true
                                        break
                                    }
                                }
                                if (released) {
                                    val dx = last.x - down.position.x
                                    val dy = last.y - down.position.y
                                    if (kotlin.math.abs(dx) > 110.dp.toPx() && kotlin.math.abs(dx) > 2.5f * kotlin.math.abs(dy) && lastT - down.uptimeMillis < 500) {
                                        goNeighbor(if (dx > 0) -1 else 1)
                                    }
                                }
                            }
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                Column(Modifier.fillMaxSize().padding(8.dp)) {
                    // 1段目: ファイル名 / 画面オン / メニュー / 閉じる
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            (if (manualName) "🐾 " else "🌱 ") + fileName.removeSuffix(".txt").removeSuffix(".TXT").ifEmpty { "…" } +
                                (if (charsetName != "UTF-8") "  [" + (MemoRepo.ENCODINGS.firstOrNull { it.first == charsetName }?.second ?: charsetName) + "]" else ""),
                            modifier = Modifier.weight(1f).clickable {
                                renameText = fileName.removeSuffix(".txt")
                                dlg = Dlg.RENAME
                            }.padding(horizontal = 8.dp, vertical = 2.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        if (remNow != null) {
                            // 設定中のリマインダー。タップで日時・繰り返しの確認（解除も可）
                            Text("⏰", modifier = Modifier.clickable { openRemind() }.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                        if (keepOn) {
                            // 点灯したままの間は🔆を表示。タップで解除
                            IconButton(onClick = {
                                applyKeepOn(false)
                                Toast.makeText(this@EditActivity, "画面の自動消灯を元に戻した", Toast.LENGTH_SHORT).show()
                            }, modifier = Modifier.size(34.dp)) { Text("🔆") }
                        }
                        Box {
                            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(34.dp)) { Text("⋮", fontSize = 26.sp, fontWeight = FontWeight.Normal) }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                CompactMenuItem(text = { Text((if (keepOn) "🌙 画面を自動消灯に戻す" else "🔆 画面を点灯したままにする")) }, onClick = {
                                    menuOpen = false
                                    applyKeepOn(!keepOn)
                                    Toast.makeText(this@EditActivity, if (keepOn) "編集中は画面を消さない設定" else "画面の自動消灯を元に戻した", Toast.LENGTH_SHORT).show()
                                })
                                CompactMenuItem(text = { Text("💡 画面の明るさを固定") }, onClick = {
                                    menuOpen = false
                                    dlg = Dlg.BRIGHT
                                })
                                if (!widgetMode) {
                                    CompactMenuItem(text = { Text("🎨 文字色・背景色の変更") }, onClick = {
                                        menuOpen = false
                                        dlg = Dlg.COLORS
                                    })
                                }
                                if (widgetMode) {
                                    CompactMenuItem(text = { Text(if (showSettings) "⚙ 設定を閉じる" else "⚙ ウィジェットの設定") }, onClick = {
                                        menuOpen = false
                                        showSettings = !showSettings
                                    })
                                }
                                if (widgetMode) {
                                    CompactMenuItem(text = { Text("🔁 表示するメモを変更") }, onClick = {
                                        menuOpen = false
                                        saveNow()
                                        startActivity(
                                            Intent(this@EditActivity, ConfigActivity::class.java)
                                                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                                                .putExtra(EXTRA_PAGE, page)
                                        )
                                        finish()
                                    })
                                }
                                if (widgetMode) {
                                    CompactMenuItem(text = { Text("📋 一覧を開く") }, onClick = {
                                        menuOpen = false
                                        closeAndSave()
                                        startActivity(Intent(this@EditActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    })
                                }
                                if (manualName) {
                                    CompactMenuItem(text = { Text("ファイル名を自動に戻す") }, onClick = {
                                        menuOpen = false
                                        dlg = Dlg.AUTONAME
                                    })
                                }
                                CompactMenuItem(text = { Text("リマインダー") }, onClick = {
                                    menuOpen = false
                                    openRemind()
                                })
                                CompactMenuItem(text = { Text("📤 共有（テキスト）") }, onClick = {
                                    menuOpen = false
                                    shareText()
                                })
                                CompactMenuItem(text = { Text("📤 共有（txtファイル）") }, onClick = {
                                    menuOpen = false
                                    shareFile()
                                })
                                CompactMenuItem(text = { Text("履歴") }, onClick = {
                                    menuOpen = false
                                    openHistory()
                                    dlg = Dlg.HISTORY
                                })
                                if (charsetName != "UTF-8") {
                                    CompactMenuItem(text = { Text("UTF-8に変換して保存") }, onClick = {
                                        menuOpen = false
                                        convertCurrent()
                                    })
                                }
                                CompactMenuItem(text = { Text("メモをクリア") }, onClick = {
                                    menuOpen = false
                                    dlg = Dlg.CLEAR
                                })
                                CompactMenuItem(text = { Text("このメモを削除") }, onClick = {
                                    menuOpen = false
                                    dlg = Dlg.DELETE
                                })
                            }
                        }
                    }
                    // 2段目: ツールバー（右端に閉じる）
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                            ToolBtn(onClick = { doUndo() }, enabled = undoMgr.canUndo) { Text("↺ 戻す") }
                            ToolBtn(onClick = { doRedo() }, enabled = undoMgr.canRedo) { Text("↻ やり直し") }
                            ToolBtn(onClick = { toggleCheckbox() }) { Text("☑ チェック") }
                            ToolBtn(onClick = {
                                lineNumbers = !lineNumbers
                                if (widgetMode) store.lineNumbersWidget = lineNumbers else store.lineNumbers = lineNumbers
                            }) { Text("# 行番号", color = if (lineNumbers) cs.primary else Color.Unspecified) }
                        }
                        IconButton(onClick = { closeAndSave() }, modifier = Modifier.size(34.dp)) { Text("✓") }
                    }
                    HorizontalDivider()
                    // 本文
                    Box(
                        (if (showSettings && widgetMode) Modifier.fillMaxWidth().height(((if (widgetMode) style.editSizeSp else 16) * 1.5f * 5 + 28).dp)
                        else Modifier.weight(1f).fillMaxWidth())
                            .padding(top = 6.dp)
                            .background(editorBg, RoundedCornerShape(8.dp))
                            .paperTexture(if (widgetMode) (if (style.paper) style.paperStrength else 0) else store.appPaper, RoundedCornerShape(8.dp))
                            .padding(10.dp)
                    ) {
                        if (loaded) {
                            val tf: @Composable (Modifier) -> Unit = { m ->
                                @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
                                androidx.compose.ui.platform.InterceptPlatformTextInput(
                                    interceptor = androidx.compose.ui.platform.PlatformTextInputInterceptor { request, next ->
                                        if (suppressIme) kotlinx.coroutines.awaitCancellation() else next.startInputMethod(request)
                                    },
                                ) {
                                BasicTextField(
                                    value = text,
                                    onValueChange = { applyText(it) },
                                    enabled = !showSettings,
                                    onTextLayout = { tl = it },
                                    textStyle = TextStyle(
                                        color = editorFg,
                                        fontSize = (if (widgetMode) style.editSizeSp else 16).sp,
                                        fontWeight = if (widgetMode && style.bold) FontWeight.Bold else FontWeight.Normal,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif,
                                        fontSynthesis = androidx.compose.ui.text.font.FontSynthesis.All,
                                        fontStyle = if (widgetMode && style.italic) FontStyle.Italic else FontStyle.Normal,
                                        textAlign = if (!widgetMode) TextAlign.Start else when (style.hAlign) {
                                            1 -> TextAlign.Center
                                            2 -> TextAlign.End
                                            else -> TextAlign.Start
                                        },
                                    ),
                                    cursorBrush = SolidColor(editorFg),
                                    modifier = m.focusRequester(focus).pointerInput(Unit) {
                                        // チェックボックス(☐/☑)をタップしたら、チェックとオフを切り替える
                                        // ダブルタップでカーソルとキーボードを消す（スクロールは可能、タップで復活）
                                        var lastUp = 0L
                                        var lastPos = androidx.compose.ui.geometry.Offset.Zero
                                        while (true) {
                                            var tapPos = androidx.compose.ui.geometry.Offset.Zero
                                            val tapped = awaitPointerEventScope {
                                                val down = awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                                val up = waitForUpOrCancellation(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                                tapPos = down.position
                                                up != null && (up.position - down.position).getDistance() < viewConfiguration.touchSlop &&
                                                    up.uptimeMillis - down.uptimeMillis < 300
                                            }
                                            if (tapped) {
                                                val now = System.currentTimeMillis()
                                                if (now - lastUp < 350 && (tapPos - lastPos).getDistance() < 60f) {
                                                    lastUp = 0L
                                                    delay(60)
                                                    text = text.copy(selection = TextRange(text.selection.end))
                                                    kb?.hide()
                                                    fm.clearFocus()
                                                } else {
                                                    lastUp = now
                                                    lastPos = tapPos
                                                    delay(60) // 文字入力欄がカーソルを動かすのを待つ
                                                    tapToggleCheckbox()
                                                }
                                            }
                                        }
                                    },
                                )
                                }
                            }
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val viewH = maxHeight // 空白部分のタップでも入力欄にフォーカスできるよう、入力欄の最小高さを表示領域に合わせる
                                Row(Modifier.fillMaxSize().verticalScroll(scrollState)) {
                                    if (lineNumbers) {
                                    val digits = (text.text.count { it == '\n' } + 1).toString().length
                                    val numW = with(androidx.compose.ui.platform.LocalDensity.current) {
                                        ((if (widgetMode) style.editSizeSp else 16) * 0.62f * digits).sp.toDp()
                                    } + 8.dp
                                    Box(Modifier.width(numW)) {
                                        val lay = tl
                                        val str = text.text
                                        if (lay != null) {
                                            val starts = ArrayList<Int>()
                                            starts.add(0)
                                            for (i in str.indices) if (str[i] == '\n') starts.add(i + 1)
                                            if (starts.size <= 3000) {
                                                starts.forEachIndexed { idx, st ->
                                                    val ln = lay.getLineForOffset(st.coerceAtMost(str.length))
                                                    val top = lay.getLineTop(ln)
                                                    Text(
                                                        "${idx + 1}",
                                                        modifier = Modifier.width(numW - 4.dp).offset { androidx.compose.ui.unit.IntOffset(0, top.toInt()) },
                                                        textAlign = TextAlign.End,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        color = editorFg.copy(alpha = 0.45f),
                                                        fontSize = (if (widgetMode) style.editSizeSp else 16).sp,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    }
                                    tf(Modifier.weight(1f).heightIn(min = viewH))
                                }
                            }
                        } else {
                            Text("読み込み中…", color = editorFg)
                        }
                    }
                    // 設定パネル
                    if (showSettings && widgetMode) {
                        Column(
                            Modifier.fillMaxWidth().weight(1f)
                                .padding(top = 6.dp).verticalScroll(rememberScrollState())
                        ) {
                            StylePanel(
                                style = shownStyle(),
                                pageCount = pageCount,
                                pageNo = page,
                                onPageCount = { pageCount = it },
                            ) { ns ->
                                if (ns.bgColor != (pageBg ?: style.bgColor)) pageBg = ns.bgColor
                                style = ns.copy(bgColor = style.bgColor)
                            }
                        }
                    }
                }
            }
            }
        }

        if (exactWarn) {
            AlertDialog(
                onDismissRequest = { exactWarn = false },
                title = { Text("通知が数分ずれる場合あり") },
                text = { Text("この端末は「アラームとリマインダー」が未許可のため、通知が指定時刻から数分ずれる場合あり。時刻どおりの通知には、設定での許可が必要。") },
                confirmButton = {
                    TextButton(onClick = {
                        exactWarn = false
                        try {
                            startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).setData(android.net.Uri.parse("package:$packageName")))
                        } catch (e: Exception) {
                            Toast.makeText(this@EditActivity, "設定画面を開けない", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("設定を開く") }
                },
                dismissButton = { TextButton(onClick = { exactWarn = false }) { Text("このまま") } },
            )
        }

        histPick?.let { h ->
            AlertDialog(
                onDismissRequest = { histPick = null },
                title = { Text("この版に戻しますか？") },
                text = { Text("${histFmt.format(Date(h.v.time))} の内容を読み込み。今の内容も履歴に残り、「↺ 戻す」でも復帰可能。") },
                confirmButton = {
                    TextButton(onClick = {
                        histPick = null
                        dlg = Dlg.NONE
                        restoreVersion(h)
                    }) { Text("戻す") }
                },
                dismissButton = { TextButton(onClick = { histPick = null }) { Text("キャンセル") } },
            )
        }

        pendingEnc?.let { b ->
            EncodingDialog(
                bytes = b,
                onOpenAs = { encOpenAs(it) },
                onConvert = { encConvert(it) },
                onCancel = { finish() },
            )
        }

        when (dlg) {
            Dlg.NONE -> {}
            Dlg.HISTORY -> AlertDialog(
                onDismissRequest = { dlg = Dlg.NONE },
                title = { Text("履歴") },
                text = {
                    val list = histItems
                    if (list == null) {
                        Text("読み込み中…")
                    } else if (list.isEmpty()) {
                        Text("履歴なし")
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                            items(list, key = { it.v.time }) { h ->
                                Column(Modifier.fillMaxWidth().clickable { histPick = h }.padding(vertical = 8.dp)) {
                                    Text(histFmt.format(Date(h.v.time)), style = MaterialTheme.typography.labelMedium)
                                    Text(
                                        h.preview.ifEmpty { "（空）" },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { dlg = Dlg.NONE }) { Text("閉じる") } },
            )
            Dlg.DELETE -> AlertDialog(
                onDismissRequest = { dlg = Dlg.NONE },
                title = { Text("このメモを削除しますか？") },
                text = { Text("txtファイルも削除。元に戻せない。") },
                confirmButton = { TextButton(onClick = { dlg = Dlg.NONE; deleteMemo() }) { Text("削除") } },
                dismissButton = { TextButton(onClick = { dlg = Dlg.NONE }) { Text("キャンセル") } },
            )
            Dlg.CLEAR -> AlertDialog(
                onDismissRequest = { dlg = Dlg.NONE },
                title = { Text("メモの内容をすべて消しますか？") },
                text = { Text("「↺ 戻す」で復帰可能（画面を閉じるまで）。") },
                confirmButton = {
                    TextButton(onClick = {
                        dlg = Dlg.NONE
                        applyText(TextFieldValue("", TextRange(0)))
                    }) { Text("クリア") }
                },
                dismissButton = { TextButton(onClick = { dlg = Dlg.NONE }) { Text("キャンセル") } },
            )
            Dlg.BRIGHT -> AlertDialog(
                onDismissRequest = { dlg = Dlg.NONE },
                title = { Text("💡 画面の明るさを固定") },
                text = {
                    Column {
                        var brOn by remember { mutableStateOf(store.brightnessLock) }
                        var brLv by remember { mutableStateOf(store.brightnessLevel) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("アプリ画面を指定の明るさに固定", Modifier.weight(1f))
                            androidx.compose.material3.Switch(checked = brOn, onCheckedChange = {
                                brOn = it
                                store.brightnessLock = it
                                com.ghghuser.fusenizetxt.data.Brightness.apply(this@EditActivity)
                            })
                        }
                        if (brOn) {
                            SliderRow("明るさ（%）", brLv, 5, 100) {
                                brLv = it
                                store.brightnessLevel = it
                                com.ghghuser.fusenizetxt.data.Brightness.apply(this@EditActivity)
                            }
                        }
                        Text("アプリを開いている間のみ有効。", style = MaterialTheme.typography.labelSmall)
                    }
                },
                confirmButton = { TextButton(onClick = { dlg = Dlg.NONE }) { Text("閉じる") } },
            )
            Dlg.AUTONAME -> AlertDialog(
                onDismissRequest = { dlg = Dlg.NONE },
                title = { Text("ファイル名を自動に戻しますか？") },
                text = {
                    Text(
                        "今のファイル名「" + fileName.removeSuffix(".txt").removeSuffix(".TXT") + "」は消え、メモの1行目から付く名前（「" +
                            MemoRepo.titleFor(text.text) + "」）へ置き換わる。以降は1行目の書き換えごとにファイル名も変更。"
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        dlg = Dlg.NONE
                        backToAutoName()
                    }) { Text("自動に戻す") }
                },
                dismissButton = { TextButton(onClick = { dlg = Dlg.NONE }) { Text("キャンセル") } },
            )
            Dlg.COLORS -> AlertDialog(
                onDismissRequest = { dlg = Dlg.NONE },
                title = { Text("文字色・背景色の変更") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ColorPickerRow("背景色", appBgSel ?: appEd ?: 0xF0F0F0, BG_PRESETS) {
                            appBgSel = it
                            store.editorBgColor = it
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("文字色", style = MaterialTheme.typography.labelLarge)
                            androidx.compose.material3.FilterChip(
                                selected = appFgSel == null,
                                onClick = {
                                    appFgSel = if (appFgSel == null) contrastTextRgb(appBgSel ?: appEd ?: 0xF0F0F0) else null
                                    store.editorTextColor = appFgSel
                                },
                                label = { Text("自動") },
                            )
                        }
                        if (appFgSel != null) {
                            ColorPickerRow("文字色", appFgSel!!, TEXT_PRESETS) {
                                appFgSel = it
                                store.editorTextColor = it
                            }
                        }
                        TextButton(onClick = {
                            appBgSel = null
                            appFgSel = null
                            store.editorBgColor = null
                            store.editorTextColor = null
                        }) { Text("既定に戻す（一覧の色に合わせる）") }
                        Text("アプリ内のすべてのメモに共通。ウィジェットの色は、ウィジェットの設定で変更。", style = MaterialTheme.typography.labelSmall)
                    }
                },
                confirmButton = { TextButton(onClick = { dlg = Dlg.NONE }) { Text("閉じる") } },
            )
            Dlg.REMIND -> AlertDialog(
                onDismissRequest = { dlg = Dlg.NONE },
                title = { Text("リマインダー") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("このメモを指定の日時に通知。通知を押すとメモが開く。", style = MaterialTheme.typography.bodySmall)
                        Text(
                            java.text.SimpleDateFormat("yyyy/MM/dd (E) HH:mm", java.util.Locale.getDefault()).format(Date(remAt)),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                val c = java.util.Calendar.getInstance().apply { timeInMillis = remAt }
                                android.app.DatePickerDialog(this@EditActivity, { _, y, m, d ->
                                    val n = java.util.Calendar.getInstance().apply { timeInMillis = remAt; set(y, m, d) }
                                    remAt = n.timeInMillis
                                }, c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH), c.get(java.util.Calendar.DAY_OF_MONTH)).show()
                            }) { Text("日付") }
                            OutlinedButton(onClick = {
                                val c = java.util.Calendar.getInstance().apply { timeInMillis = remAt }
                                android.app.TimePickerDialog(this@EditActivity, { _, h, mi ->
                                    val n = java.util.Calendar.getInstance().apply { timeInMillis = remAt; set(java.util.Calendar.HOUR_OF_DAY, h); set(java.util.Calendar.MINUTE, mi); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }
                                    remAt = n.timeInMillis
                                }, c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE), true).show()
                            }) { Text("時刻") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("1回だけ", "毎日", "毎週").forEachIndexed { i, l ->
                                androidx.compose.material3.FilterChip(selected = remRepeat == i, onClick = { remRepeat = i }, label = { Text(l) })
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (remAt <= System.currentTimeMillis()) {
                            Toast.makeText(this@EditActivity, "未来の日時を指定", Toast.LENGTH_SHORT).show()
                        } else {
                            dlg = Dlg.NONE
                            setReminder(remAt, remRepeat)
                        }
                    }) { Text("設定") }
                },
                dismissButton = {
                    Row {
                        if (remExists) TextButton(onClick = { dlg = Dlg.NONE; clearReminder() }) { Text("解除") }
                        TextButton(onClick = { dlg = Dlg.NONE }) { Text("キャンセル") }
                    }
                },
            )
            Dlg.RENAME -> AlertDialog(
                onDismissRequest = { dlg = Dlg.NONE },
                title = { Text("ファイル名の変更") },
                text = {
                    Column {
                        Text("手動で決めた場合、1行目を書き換えてもファイル名は変更なし。", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = renameText,
                            onValueChange = { renameText = it },
                            singleLine = true,
                            label = { Text("ファイル名（.txtは自動）") },
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        dlg = Dlg.NONE
                        if (renameText.isNotBlank()) renameManually(renameText)
                    }) { Text("変更") }
                },
                dismissButton = { TextButton(onClick = { dlg = Dlg.NONE }) { Text("キャンセル") } },
            )
        }
        dupRenameBase?.let { b ->
            AlertDialog(
                onDismissRequest = { dupRenameBase = null },
                title = { Text("同名のファイルあり") },
                text = { Text("「${MemoRepo.sanitizeBase(b)}.txt」は保存先に既存。続けると末尾に (2) などを付けて変更。") },
                confirmButton = {
                    TextButton(onClick = {
                        dupRenameBase = null
                        renameManually(b, confirmedDup = true)
                    }) { Text("連番を付けて変更") }
                },
                dismissButton = { TextButton(onClick = { dupRenameBase = null }) { Text("戻る") } },
            )
        }
    }
}

/** 少し間隔を詰めたメニュー項目 */
@Composable
private fun CompactMenuItem(text: @Composable () -> Unit, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
    ) { text() }
}

/** 薄めのツールバーボタン */
@Composable
private fun ToolBtn(onClick: () -> Unit, enabled: Boolean = true, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
        modifier = Modifier.height(30.dp),
        content = content,
    )
}
