package cn.dandaner.tvadb.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import cn.dandaner.tvadb.core.AdbAddress
import cn.dandaner.tvadb.core.AdbInstall
import cn.dandaner.tvadb.core.AdbText
import cn.dandaner.tvadb.core.adb.AdbConnection
import cn.dandaner.tvadb.core.adb.AdbKey
import java.io.File
import java.io.IOException
import java.util.Base64

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * 全局只有一条 adb 连接：连上就复用，断了下次操作自动重连。
 * 认证密钥存在应用私有目录里，只生成一次 —— 电视上授权一次之后一直有效。
 */
class TvController(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("tvadb", Context.MODE_PRIVATE)
    private val lock = Any()
    private var connection: AdbConnection? = null
    private val main = Handler(Looper.getMainLooper())

    var host: String
        get() = prefs.getString(KEY_HOST, null) ?: DEFAULT_HOST
        set(value) {
            val text = value.trim()
            if (text != host) {
                prefs.edit().putString(KEY_HOST, text).apply()
                reset()
            }
        }

    var port: Int
        get() = prefs.getInt(KEY_PORT, AdbAddress.DEFAULT_PORT)
        set(value) {
            if (value != port) {
                prefs.edit().putInt(KEY_PORT, value).apply()
                reset()
            }
        }

    val address: String get() = "$host:$port"

    /** 电视原来的输入法，装 ADBKeyboard 之前记下来。 */
    var previousIme: String?
        get() = prefs.getString(KEY_PREV_IME, null)
        set(value) {
            prefs.edit().putString(KEY_PREV_IME, value).apply()
        }

    fun reset() {
        synchronized(lock) {
            connection?.close()
            connection = null
        }
    }

    /** 密钥只生成一次：存 PKCS#8 到私有目录，电视记住的是它的公钥。 */
    fun key(): AdbKey {
        val file = File(appContext.filesDir, "adbkey.pk8")
        if (file.isFile) {
            try {
                return AdbKey.fromPkcs8(file.readBytes())
            } catch (e: Exception) {
                file.delete()
            }
        }
        val generated = AdbKey.generate()
        file.writeBytes(generated.pkcs8())
        return generated
    }

    fun publicKey(): String = key().publicKeyString()

    fun isConnected(): Boolean = synchronized(lock) {
        connection?.let { !it.isClosed } ?: false
    }

    /** 拿一条可用连接；失败抛 IOException（网络不通 / 授权没通过）。 */
    fun connection(timeoutMs: Int = 120_000, onWaiting: () -> Unit = {}): AdbConnection {
        synchronized(lock) {
            val existing = connection
            if (existing != null && !existing.isClosed) return existing
            existing?.close()
            val connected = AdbConnection.connect(
                host, port, key(), timeoutMs
            ) {
                main.post { onWaiting() }
            }
            connection = connected
            return connected
        }
    }

    fun probe(): String {
        val output = connection(180_000).exec(
            "getprop ro.product.manufacturer; getprop ro.product.model; " +
                "getprop ro.build.version.release",
            30_000
        )
        val parts = output.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.isEmpty()) "已连接" else parts.joinToString(" / ")
    }

    /** 把 APK 复制到缓存目录（顺便拿到准确大小），再流式装到电视上。 */
    fun installApk(
        uri: Uri,
        displayName: String,
        onProgress: (Int) -> Unit,
        onStage: (String) -> Unit
    ): String {
        val cached = File(appContext.cacheDir, "upload.apk")
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            cached.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
        } ?: throw IOException("读不到这个文件")

        val name = displayName.ifBlank { "app.apk" }
        onStage("正在上传安装包…")
        cached.inputStream().use { stream ->
            val result = AdbInstall.install(
                connection(300_000), stream, cached.length(), name,
                { percent -> onProgress(percent) },
                { stage -> onStage(stage) }
            )
            cached.delete()
            return result
        }
    }

    fun imeInstalled(): Boolean = AdbText.isImeInstalled(connection())

    fun currentIme(): String = AdbText.currentIme(connection())

    /** 装 ADBKeyboard 并切成当前输入法（中文输入靠它）。 */
    fun installIme(onProgress: (Int) -> Unit): String {
        val apk = File(appContext.cacheDir, "adbkeyboard.apk")
        appContext.assets.open("adbkeyboard.apk").use { input ->
            apk.outputStream().use { output -> input.copyTo(output) }
        }
        val connection = connection(300_000)
        val before = runCatching { AdbText.currentIme(connection) }
            .getOrNull()?.trim().orEmpty()
        if (before.isNotEmpty() && before != AdbText.IME_COMPONENT) previousIme = before

        apk.inputStream().use { stream ->
            AdbInstall.install(connection, stream, apk.length(), "adbkeyboard.apk", onProgress, null)
        }
        connection.exec(
            "ime enable ${AdbText.IME_COMPONENT}; ime set ${AdbText.IME_COMPONENT}",
            30_000
        )
        val now = AdbText.currentIme(connection)
        if (now != AdbText.IME_COMPONENT) {
            connection.exec(
                "settings put secure default_input_method ${AdbText.IME_COMPONENT}",
                20_000
            )
        }
        return AdbText.currentIme(connection)
    }

    fun restoreIme(): String {
        val target = previousIme
        if (target.isNullOrEmpty()) throw IOException("没有记录到电视原来的输入法")
        val connection = connection()
        connection.exec("ime set $target", 20_000)
        return AdbText.currentIme(connection)
    }

    fun sendText(text: String, useIme: Boolean): String =
        AdbText.send(connection(), text, useIme)

    // ---------------------------------------------------------------- 实时同步

    private val syncExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "tvadb-live-sync").apply { isDaemon = true }
    }
    private val syncDispatcher = syncExecutor.asCoroutineDispatcher()

    /** 已经推到电视上的文字（同步基准）。 */
    @Volatile
    var lastPushedText: String? = null
        private set

    fun setSyncBaseline(text: String?) {
        lastPushedText = text
    }

    /** 手机 → 电视：只把差异打过去；返回 true 表示做了改动。 */
    suspend fun livePush(text: String): Boolean = kotlinx.coroutines.withContext(syncDispatcher) {
        val plan = AdbText.plan(lastPushedText ?: "", text)
        if (plan.op == AdbText.SyncOp.NONE) return@withContext false
        AdbText.applyLive(connection(), plan)
        lastPushedText = text
        true
    }

    /** 电视 → 手机：读电视当前输入框的内容，没有输入框返回 null。 */
    suspend fun liveRead(): String? = kotlinx.coroutines.withContext(syncDispatcher) {
        val result = runCatching { AdbText.focusedText(connection()) }
        android.util.Log.d("tvadb-sync", "read -> " + result.getOrNull() + " err=" + result.exceptionOrNull())
        result.getOrNull()
    }

    fun keyEvent(name: String): String =
        connection().exec(AdbText.keyEventCommand(name), 20_000).trim()

    companion object {
        const val DEFAULT_HOST = "192.168.0.123"
        private const val KEY_HOST = "host"
        private const val KEY_PORT = "port"
        private const val KEY_PREV_IME = "previous_ime"
    }
}

/** base64 只是为了让 UI 层确认编码没跑偏。 */
fun encodeBase64(text: String): String =
    Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
