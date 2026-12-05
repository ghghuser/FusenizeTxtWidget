@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.ghghuser.fusenizetxt.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import com.ghghuser.fusenizetxt.FusenApp
import androidx.compose.foundation.combinedClickable
import kotlinx.coroutines.sync.withLock
import com.ghghuser.fusenizetxt.data.Failure
import com.ghghuser.fusenizetxt.data.Importer
import com.ghghuser.fusenizetxt.data.MemoRepo
import com.ghghuser.fusenizetxt.data.Store
import com.ghghuser.fusenizetxt.data.rgbToArgb
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class MemoRow(
    val uri: Uri,
    val name: String,
    val modified: Long,
    val created: Long,
    val fav: Boolean,
    val manual: Boolean,
    val size: Long,
    val rem: com.ghghuser.fusenizetxt.data.Reminder? = null,
)

/** アプリアイコンから起動した時の一覧画面（開いたファイル / フォルダ内） */
class MainActivity : ComponentActivity() {
    private val dateFmt = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault())
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FusenTheme { MainScreen() } }
    }

    override fun onResume() {
        super.onResume()
        com.ghghuser.fusenizetxt.data.Brightness.apply(this)
    }

    private var lastOpen = 0L

    private fun openEditor(uri: Uri, isNew: Boolean = false, nav: List<Uri> = emptyList()) {
        // 反応が遅い時の連続タップで編集画面が重なって開くのを防ぐ
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastOpen < 1200) return
        lastOpen = now
        val it = Intent(this, EditActivity::class.java).putExtra(EditActivity.EXTRA_URI, uri.toString()).putExtra(EditActivity.EXTRA_NEW, isNew)
        // 編集画面で左右スワイプして前後のメモへ移れるよう、一覧の並び（開いたメモの前後200件まで）を渡す
        val idx = nav.indexOf(uri)
        if (idx >= 0) {
            val from = maxOf(0, idx - 200)
            val sub = nav.subList(from, minOf(nav.size, idx + 201))
            it.putStringArrayListExtra(EditActivity.EXTRA_NAV, ArrayList(sub.map { u -> u.toString() }))
            it.putExtra(EditActivity.EXTRA_NAV_IDX, idx - from)
        }
        startActivity(it)
    }

    private fun loadRows(store: Store, tab: Int): List<MemoRow> {
        val fav = store.favorites()
        val man = store.manualSet()
        val rems = com.ghghuser.fusenizetxt.data.Reminders.all(this)
        fun make(uri: Uri, name: String, mod: Long, size: Long): MemoRow {
            val key = uri.toString()
            return MemoRow(uri, name, mod, store.createdAt(key) ?: mod, key in fav, key in man || !MemoRepo.hasNumberPrefix(name), size, rems[key])
        }
        return if (tab == 1) {
            MemoRepo.listTxt(this).map { make(it.uri, it.name, it.lastModified, it.size) }
        } else {
            store.recents().mapNotNull { u ->
                val uri = Uri.parse(u)
                val name = MemoRepo.displayName(this, uri) ?: return@mapNotNull null
                make(uri, name, MemoRepo.lastModified(this, uri), MemoRepo.size(this, uri))
            }
        }
    }

    @Composable
    private fun MainScreen() {
        val store = remember { Store(this) }
        var tab by remember { mutableIntStateOf(0) }
        var tick by remember { mutableIntStateOf(0) }
        var sort by remember { mutableIntStateOf(store.sortMode) }
        var sortRev by remember { mutableStateOf(store.sortReverse) }
        var creating by remember { mutableStateOf(false) }
        var rows by remember { mutableStateOf<List<MemoRow>>(emptyList()) }
        var listBg by remember { mutableStateOf(store.listBgColor) }
        var listAlpha by remember { mutableIntStateOf(store.listBgAlpha) }
        var listFg by remember { mutableStateOf(store.listTextColor) }
        var storage by remember { mutableStateOf(MemoRepo.storageLabel(this)) }
        var paper by remember { mutableIntStateOf(store.appPaper) }
        var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
        var confirmDelete by remember { mutableStateOf(false) }
        var remDetail by remember { mutableStateOf<MemoRow?>(null) }
        androidx.activity.compose.BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            val obs = LifecycleEventObserver { _, e ->
                if (e == Lifecycle.Event.ON_RESUME) {
                    storage = MemoRepo.storageLabel(this@MainActivity)
                    listBg = store.listBgColor
                    listAlpha = store.listBgAlpha
                    listFg = store.listTextColor
                    paper = store.appPaper
                    tick++
                    // 直前の編集画面の保存・改名が少し遅れて終わる場合に備えて、もう一度読み直す
                    lifecycleScope.launch {
                        kotlinx.coroutines.delay(800)
                        tick++
                    }
                }
            }
            owner.lifecycle.addObserver(obs)
            onDispose { owner.lifecycle.removeObserver(obs) }
        }

        LaunchedEffect(tab, tick, storage) {
            // 保存（名前の変更を含む）の完了を待ってから読み込む
            rows = FusenApp.saveMutex.withLock { withContext(Dispatchers.IO) { loadRows(store, tab) } }
        }

        val sorted = remember(rows, sort, sortRev) {
            val asc = (sort == Store.SORT_NAME) != sortRev
            val cmp: Comparator<MemoRow> = when (sort) {
                Store.SORT_CREATED -> compareBy { it.created }
                Store.SORT_NAME -> Comparator { x, y -> MemoRepo.naturalCompare(x.name.lowercase(), y.name.lowercase()) }
                else -> compareBy { it.modified }
            }
            val base = rows.sortedWith(if (asc) cmp else cmp.reversed())
            base.sortedByDescending { it.fav } // sortedBy は安定ソート → お気に入りが最上段
        }

        val cs = listBg?.let { tintedScheme(Color(rgbToArgb(it))) } ?: MaterialTheme.colorScheme
        val bg = listBg?.let { Color(rgbToArgb(it, listAlpha)) } ?: cs.background.copy(alpha = listAlpha / 255f)
        val onBg = listFg?.let { Color(rgbToArgb(it)) } ?: if (listBg == null) cs.onBackground else cs.onSurface

        MaterialTheme(colorScheme = cs) {
        Scaffold(
            containerColor = Color.Transparent,
            modifier = Modifier.fillMaxSize().background(bg).paperTexture(paper * listAlpha / 255),
            floatingActionButton = {
                FloatingActionButton(onClick = {
                    if (creating) return@FloatingActionButton // 連打でファイルが連続作成されるのを防ぐ
                    creating = true
                    lifecycleScope.launch {
                        val s = withContext(Dispatchers.IO) { MemoRepo.createNew(this@MainActivity) }
                        kotlinx.coroutines.delay(600)
                        creating = false
                        if (s != null) openEditor(s.uri, isNew = true)
                        else toast("作成に失敗" + Failure.suffix())
                    }
                }) { Text("＋", fontSize = 24.sp) }
            },
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                if (selected.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { selected = emptySet() }) { Text("✕ 解除", color = onBg) }
                        Text("${selected.size}件選択", modifier = Modifier.weight(1f), color = onBg)
                        TextButton(onClick = { selected = sorted.map { it.uri.toString() }.toSet() }) { Text("全選択", color = onBg) }
                        TextButton(onClick = { confirmDelete = true }) { Text("🗑 削除", color = Color(0xFFE57373)) }
                    }
                } else
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("FusenizeTxt", modifier = Modifier.weight(1f).padding(start = 16.dp), style = MaterialTheme.typography.titleLarge, color = onBg)
                    var sortMenu by remember { mutableStateOf(false) }
                    val sortLabels = listOf(Store.SORT_UPDATED to "更新日時", Store.SORT_CREATED to "作成日時", Store.SORT_NAME to "名前")
                    Box {
                        OutlinedButton(onClick = { sortMenu = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)) {
                            Text((sortLabels.firstOrNull { it.first == sort }?.second ?: "更新日時") + (if ((sort == Store.SORT_NAME) != sortRev) " ▲" else " ▼"), color = onBg, style = MaterialTheme.typography.labelMedium)
                        }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            sortLabels.forEach { (m, l) ->
                                DropdownMenuItem(
                                    text = { Text((if (sort == m) (if ((m == Store.SORT_NAME) != sortRev) "▲ " else "▼ ") else "　") + l) },
                                    onClick = {
                                        // 選択中の項目をもう一度押すと昇順/降順を入れ替える
                                        if (sort == m) sortRev = !sortRev else { sort = m; sortRev = false }
                                        store.sortMode = sort
                                        store.sortReverse = sortRev
                                        sortMenu = false
                                    },
                                )
                            }
                        }
                    }
                    IconButton(onClick = { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }, modifier = Modifier.size(52.dp)) { Text("⚙", fontSize = 28.sp, color = onBg) }
                }
                TabRow(selectedTabIndex = tab, containerColor = Color.Transparent, contentColor = onBg) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("開いたファイル") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("フォルダ内") })
                }
                if (tab == 1) {
                    Text(
                        "保存先: $storage",
                        modifier = Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = onBg.copy(alpha = 0.6f),
                    )
                }
                if (tab == 1 && !MemoRepo.usingTree(this@MainActivity)) {
                    val note = Store(this@MainActivity).storageNote
                    if (note.isNotEmpty()) {
                        Text(
                            "保存先の作成について: $note",
                            modifier = Modifier.padding(horizontal = 16.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = onBg.copy(alpha = 0.6f),
                        )
                    }
                }
                if (sorted.isEmpty()) {
                    Text(
                        if (tab == 0) "開いたメモなし\n「フォルダ内」タブか＋から開く" else "txtなし\n＋で作成",
                        modifier = Modifier.padding(16.dp), color = onBg,
                    )
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(sorted, key = { it.uri.toString() }) { r ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(if (r.uri.toString() in selected) onBg.copy(alpha = 0.18f) else Color.Transparent)
                                    .combinedClickable(
                                        onClick = {
                                            val k = r.uri.toString()
                                            if (selected.isNotEmpty()) selected = if (k in selected) selected - k else selected + k
                                            else openEditor(r.uri, nav = sorted.map { it.uri })
                                        },
                                        onLongClick = {
                                            val k = r.uri.toString()
                                            selected = if (k in selected) selected - k else selected + k
                                        },
                                    )
                                    .padding(start = 16.dp, top = 3.dp, bottom = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        // リマインダー設定中は🐾/🌱を⏰に置き換え（タップで日時・繰り返しを表示）
                                        Text(
                                            (if (r.uri.toString() in selected) "☑ " else if (selected.isNotEmpty()) "☐ " else "") +
                                                (if (r.rem != null) "" else if (r.manual) "🐾 " else "🌱 "),
                                            color = onBg, style = MaterialTheme.typography.bodyLarge)
                                        if (r.rem != null) {
                                            Text("⏰ ", color = onBg, style = MaterialTheme.typography.bodyLarge,
                                                modifier = Modifier.clickable { remDetail = r }.padding(vertical = 2.dp))
                                        }
                                        Text(
                                            MemoRepo.shownTitle(r.name, r.manual),
                                            modifier = Modifier.weight(1f, fill = false),
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, color = onBg, style = MaterialTheme.typography.bodyLarge)
                                    }
                                    Row(Modifier.fillMaxWidth()) {
                                        Text(
                                            if (r.modified > 0) dateFmt.format(Date(r.modified)) else "",
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = onBg.copy(alpha = 0.5f),
                                        )
                                        Text(
                                            MemoRepo.formatSize(r.size),
                                            modifier = Modifier.padding(end = 8.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = onBg.copy(alpha = 0.5f),
                                        )
                                    }
                                }
                                IconButton(onClick = {
                                    store.setFavorite(r.uri.toString(), !r.fav)
                                    rows = rows.map { if (it.uri == r.uri) it.copy(fav = !r.fav) else it }
                                }) { Text(if (r.fav) "★" else "☆", color = if (r.fav) Color(0xFFFFC107) else onBg.copy(alpha = 0.6f)) }
                            }
                            HorizontalDivider(color = onBg.copy(alpha = 0.12f))
                        }
                    }
                }
            }
        }
            remDetail?.let { d ->
                val rm = d.rem
                AlertDialog(
                    onDismissRequest = { remDetail = null },
                    title = { Text("リマインダー") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(MemoRepo.shownTitle(d.name, d.manual), style = MaterialTheme.typography.bodySmall)
                            if (rm != null) {
                                val next = com.ghghuser.fusenizetxt.data.Reminders.nextAfter(rm, System.currentTimeMillis()) ?: rm.time
                                Text(SimpleDateFormat("yyyy/MM/dd (E) HH:mm", Locale.getDefault()).format(Date(next)), style = MaterialTheme.typography.titleMedium)
                                Text("繰り返し: " + listOf("1回だけ", "毎日", "毎週").getOrElse(rm.repeat) { "1回だけ" })
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { remDetail = null }) { Text("閉じる") } },
                )
            }
            if (confirmDelete) {
                AlertDialog(
                    onDismissRequest = { confirmDelete = false },
                    title = { Text("${selected.size}件のメモを削除しますか？") },
                    text = { Text("選んだメモのtxtファイルを削除。元に戻せない。ウィジェットに設定中のメモは未設定に戻る。") },
                    confirmButton = {
                        TextButton(onClick = {
                            val targets = selected.toList()
                            confirmDelete = false
                            selected = emptySet()
                            lifecycleScope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    var n = 0
                                    FusenApp.saveMutex.withLock {
                                        for (k in targets) {
                                            val u = Uri.parse(k)
                                            if (MemoRepo.delete(applicationContext, u)) {
                                                com.ghghuser.fusenizetxt.data.Drafts.delete(applicationContext, u)
                                                store.removeUri(k)
                                                n++
                                            }
                                        }
                                    }
                                    n
                                }
                                toast(if (ok == targets.size) "${ok}件を削除" else "${ok}件を削除（${targets.size - ok}件は削除に失敗${Failure.suffix()}）")
                                FusenApp.refreshWidgets(applicationContext)
                                tick++
                            }
                        }) { Text("削除", color = Color(0xFFE57373)) }
                    },
                    dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("キャンセル") } },
                )
            }
        }
    }
}
