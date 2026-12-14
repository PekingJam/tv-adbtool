package cn.dandaner.tvadb.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.dandaner.tvadb.core.AdbText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Sakura = Color(0xFFB3475E)
private val SakuraSoft = Color(0xFFFCEEF1)
private val InkWash = Color(0xFFF6F4F5)
private val TextMain = Color(0xFF2B2224)
private val TextSub = Color(0xFF7A6E71)

data class PickedApk(val uri: Uri, val name: String, val size: Long)

class AppModel(val controller: TvController) {
    var host by mutableStateOf(controller.host)
    var port by mutableStateOf(controller.port.toString())
    var status by mutableStateOf("未连接")
    var busy by mutableStateOf(false)
    var waiting by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var progress by mutableStateOf<Int?>(null)
    var stage by mutableStateOf("")
    var text by mutableStateOf("")
    var liveSync by mutableStateOf(false)
    var remoteSync by mutableStateOf(false)
    var syncStatus by mutableStateOf("")
    var pushing by mutableStateOf(false)
    var imeInstalled by mutableStateOf<Boolean?>(null)
    var imeCurrent by mutableStateOf("")
    var picked by mutableStateOf<PickedApk?>(null)

    fun run(scope: CoroutineScope, block: suspend () -> String) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { block() }
                message = result.ifBlank { "完成" }
            } catch (e: Throwable) {
                message = e.message ?: e.javaClass.simpleName
                if (e is cn.dandaner.tvadb.core.adb.AdbConnection.AuthException) {
                    waiting = false
                }
            } finally {
                busy = false
                waiting = false
                progress = null
                stage = ""
            }
        }
    }

    fun runQuiet(scope: CoroutineScope, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: Throwable) {
                message = e.message ?: e.javaClass.simpleName
            } finally {
                busy = false
                waiting = false
                progress = null
                stage = ""
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    private lateinit var model: AppModel

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (ignored: Exception) {
        }
        model.picked = readPicked(uri)
    }

    private fun readPicked(uri: Uri): PickedApk {
        var name = uri.lastPathSegment ?: "app.apk"
        var size = 0L
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) cursor.getString(nameIndex)?.let { name = it }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
        return PickedApk(uri, name, size)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = AppModel(TvController(this))
        setContent {
            LightTheme {
                Surface(Modifier.fillMaxSize(), color = InkWash) {
                    TvScreen(model) { picker.launch(arrayOf("*/*")) }
                }
            }
        }
    }
}

@Composable
private fun LightTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Sakura,
            onPrimary = Color.White,
            primaryContainer = SakuraSoft,
            onPrimaryContainer = Sakura,
            surface = Color.White,
            background = InkWash,
            onSurface = TextMain,
            onSurfaceVariant = TextSub
        ),
        content = content
    )
}

@Composable
private fun TvScreen(model: AppModel, pick: () -> Unit) {
    val scope = rememberCoroutineScope()
    val controller = model.controller
    val context = LocalContext.current

    LaunchedEffect(model.message) {
        model.message?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
    }

    // 手机 → 电视：进入同步时以电视现有内容为基准，之后每 250ms 合并一次输入
    LaunchedEffect(model.liveSync) {
        if (!model.liveSync) return@LaunchedEffect
        val remote = withContext(Dispatchers.IO) {
            runCatching { controller.liveRead() }.getOrNull()
        }
        if (remote != null) controller.setSyncBaseline(remote)
        snapshotFlow { model.text }.debounce(250).collectLatest { text ->
            if (!model.liveSync) return@collectLatest
            model.pushing = true
            try {
                val changed = withContext(Dispatchers.IO) { controller.livePush(text) }
                if (changed) model.syncStatus = "已同步 ${text.length} 字"
            } catch (e: Exception) {
                model.syncStatus = e.message ?: "同步失败"
            } finally {
                model.pushing = false
            }
        }
    }

    // 电视 → 手机：每 2 秒读一次电视输入框，只有「电视上的内容变了」才回填，
    // 避免把输入框的占位提示文字当成用户输入。
    LaunchedEffect(model.remoteSync) {
        var misses = 0
        var previous: String? = null
        while (model.remoteSync) {
            delay(2000)
            if (!model.remoteSync) break
            if (model.pushing) continue
            val remote = withContext(Dispatchers.IO) {
                runCatching { controller.liveRead() }.getOrNull()
            }
            if (remote == null) {
                misses++
                if (misses == 3) {
                    model.syncStatus = "读不到电视输入框：电视上要有一个输入框在焦点上（有的电视没有 uiautomator）"
                }
                continue
            }
            misses = 0
            val changed = previous != null && remote != previous
            android.util.Log.d("tvadb-sync", "pull remote=$remote prev=$previous changed=$changed local=${model.text} pushed=${controller.lastPushedText}")
            previous = remote
            if (changed && remote != model.text && remote != controller.lastPushedText) {
                controller.setSyncBaseline(remote)
                model.text = remote
                model.syncStatus = "已接收电视端的修改"
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("电视助手", fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = TextMain)
        Text(
            "通过 WiFi ADB 给电视装应用、往电视输入框打字",
            fontSize = 13.sp, color = TextSub
        )

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionTitle("电视地址")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = model.host,
                        onValueChange = { model.host = it },
                        label = { Text("IP 地址") },
                        singleLine = true,
                        modifier = Modifier.weight(2f)
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = model.port,
                        onValueChange = { text -> model.port = text.filter { it.isDigit() }.take(5) },
                        label = { Text("端口") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            val portValue = model.port.toIntOrNull() ?: 5555
                            controller.host = model.host
                            controller.port = portValue
                            controller.reset()
                            model.waiting = true
                            model.run(scope) {
                                val info = controller.probe()
                                model.status = "已连接：$info"
                                model.imeInstalled =
                                    runCatching { controller.imeInstalled() }.getOrNull()
                                model.imeCurrent =
                                    runCatching { controller.currentIme() }.getOrNull().orEmpty()
                                "已连接 $info"
                            }
                        },
                        enabled = !model.busy
                    ) { Text("连接") }

                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            controller.reset()
                            model.status = "未连接"
                            model.message = "已断开"
                        },
                        enabled = !model.busy
                    ) { Text("断开") }

                    Spacer(Modifier.width(12.dp))
                    Text(model.status, fontSize = 13.sp, color = TextSub)
                }
                Text(
                    "首次连接时电视会弹出「允许 USB 调试」。勾选「一律允许使用这台计算机」再点允许，以后不用再授权。",
                    fontSize = 12.sp, color = TextSub
                )
                if (model.waiting) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.height(16.dp).width(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("等电视确认…请到电视上点「允许」", fontSize = 13.sp, color = Sakura)
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionTitle("安装应用")
                val picked = model.picked
                Text(
                    picked?.let { "${it.name}  ${formatSize(it.size)}" } ?: "还没有选择安装包",
                    fontSize = 13.sp, color = if (picked == null) TextSub else TextMain
                )
                Row {
                    Button(onClick = pick, enabled = !model.busy) { Text("选择 APK") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val apk = model.picked ?: return@Button
                            model.progress = 0
                            model.run(scope) {
                                controller.installApk(
                                    apk.uri, apk.name,
                                    { percent -> model.progress = percent },
                                    { stage -> model.stage = stage }
                                )
                                model.status = "已连接"
                                "安装成功：${apk.name}"
                            }
                        },
                        enabled = !model.busy && picked != null
                    ) { Text("安装到电视") }
                }
                model.progress?.let { percent ->
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "${model.stage.ifEmpty { "正在传输…" }}  $percent%",
                        fontSize = 12.sp, color = TextSub
                    )
                }
            }
        }

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionTitle("输入文字")
                OutlinedTextField(
                    value = model.text,
                    onValueChange = { model.text = it },
                    label = { Text("要打到电视输入框里的文字") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            val content = model.text
                            if (content.isBlank()) return@Button
                            val needsIme = model.liveSync || !AdbText.isPlainAscii(content)
                            model.run(scope) {
                                if (needsIme) {
                                    val current = controller.currentIme()
                                    if (current != AdbText.IME_COMPONENT) {
                                        throw IllegalStateException(
                                            "电视当前输入法不是 ADBKeyboard，先点下面的「安装并启用」"
                                        )
                                    }
                                }
                                controller.sendText(content, needsIme)
                                controller.setSyncBaseline(content)
                                "已发送到电视"
                            }
                        },
                        enabled = !model.busy && model.text.isNotBlank()
                    ) { Text("发送") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            model.run(scope) {
                                controller.connection().exec(AdbText.clearCommand(), 20_000)
                                controller.setSyncBaseline("")
                                model.syncStatus = ""
                                "已清空电视输入框"
                            }
                        },
                        enabled = !model.busy
                    ) { Text("清空电视输入框") }
                }
                HorizontalDivider(color = Color(0xFFF0EAEC))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = model.liveSync,
                        onCheckedChange = { on ->
                            if (!on) {
                                model.liveSync = false
                                model.syncStatus = ""
                            } else if (model.imeCurrent != AdbText.IME_COMPONENT) {
                                model.message = "实时同步要让电视的输入法是 ADBKeyboard，先在下面点「安装并启用」"
                            } else {
                                model.liveSync = true
                                model.syncStatus = "正在对齐电视…"
                            }
                        }
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("实时同步（打字即发）", fontSize = 14.sp, color = TextMain)
                        Text(
                            "边打边发到电视，只传改动的部分；退格/粘贴会整段重发",
                            fontSize = 12.sp, color = TextSub
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = model.remoteSync,
                        onCheckedChange = { on ->
                            model.remoteSync = on
                            if (on) model.syncStatus = "正在读取电视输入框…"
                        }
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("同步电视端的修改", fontSize = 14.sp, color = TextMain)
                        Text(
                            "每 2 秒读一次电视输入框；在电视上改字，手机上也会跟着变",
                            fontSize = 12.sp, color = TextSub
                        )
                    }
                }
                TextButton(
                    onClick = {
                        model.run(scope) {
                            val remote = controller.liveRead()
                                ?: throw IllegalStateException("读不到电视输入框：确认电视上有输入框在焦点上")
                            controller.setSyncBaseline(remote)
                            model.text = remote
                            "已读入电视上的内容"
                        }
                    },
                    enabled = !model.busy
                ) { Text("立即读入电视内容") }
                if (model.syncStatus.isNotEmpty()) {
                    Text(model.syncStatus, fontSize = 12.sp, color = Sakura)
                }
            }
        }

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionTitle("中文输入组件")
                val installed = model.imeInstalled
                val active = model.imeCurrent == AdbText.IME_COMPONENT
                Text(
                    when {
                        installed == null -> "状态未知，先连接电视"
                        !installed -> "电视上还没有安装 ADBKeyboard"
                        active -> "已安装，且是电视当前输入法"
                        else -> "已安装，但电视当前输入法不是它"
                    },
                    fontSize = 13.sp,
                    color = when {
                        active -> Color(0xFF2E7D4F)
                        installed == false -> TextSub
                        else -> Sakura
                    }
                )
                Row {
                    Button(
                        onClick = {
                            model.progress = 0
                            model.run(scope) {
                                controller.installIme { percent -> model.progress = percent }
                                model.imeInstalled = true
                                model.imeCurrent = controller.currentIme()
                                "输入法组件已就绪"
                            }
                        },
                        enabled = !model.busy
                    ) { Text(if (installed == true) "重新启用" else "安装并启用") }

                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            model.run(scope) {
                                val ime = controller.restoreIme()
                                model.imeCurrent = ime
                                "已切回电视原来的输入法：$ime"
                            }
                        },
                        enabled = !model.busy && controller.previousIme != null
                    ) { Text("恢复原输入法") }

                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = {
                            model.run(scope) {
                                model.imeInstalled = controller.imeInstalled()
                                model.imeCurrent = controller.currentIme()
                                "状态已刷新"
                            }
                        },
                        enabled = !model.busy
                    ) { Text("刷新") }
                }
                Text(
                    "ADBKeyboard 是开源的输入法（senzhk/ADBKeyBoard），只有它能把中文直接提交到电视输入框。",
                    fontSize = 12.sp, color = TextSub
                )
            }
        }

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("电视按键")
                KeyRow(model, scope, listOf("返回" to "KEYCODE_BACK", "主页" to "KEYCODE_HOME", "确定" to "KEYCODE_DPAD_CENTER"))
                KeyRow(
                    model, scope,
                    listOf("上" to "KEYCODE_DPAD_UP", "下" to "KEYCODE_DPAD_DOWN", "左" to "KEYCODE_DPAD_LEFT", "右" to "KEYCODE_DPAD_RIGHT")
                )
            }
        }

        model.message?.let { text ->
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = SakuraSoft)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(text, fontSize = 13.sp, color = TextMain)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "密钥只保存在本机，电视授权一次后一直信任这台手机。",
            fontSize = 12.sp, color = TextSub
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun KeyRow(model: AppModel, scope: CoroutineScope, keys: List<Pair<String, String>>) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        keys.forEach { (label, code) ->
            OutlinedButton(
                onClick = {
                    model.runQuiet(scope) {
                        model.controller.keyEvent(code)
                    }
                },
                enabled = !model.busy,
                modifier = Modifier.weight(1f)
            ) { Text(label, fontSize = 14.sp) }
        }
        if (keys.size < 4) {
            repeat(4 - keys.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = TextMain)
    }
    HorizontalDivider(color = Color(0xFFF0EAEC))
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0) return ""
    if (bytes < 1024) return "$bytes B"
    if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0)
    return String.format("%.1f MB", bytes / 1024.0 / 1024.0)
}
