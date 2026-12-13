package cn.dandaner.tvadb.cli

import cn.dandaner.tvadb.core.AdbAddress
import cn.dandaner.tvadb.core.AdbInstall
import cn.dandaner.tvadb.core.AdbText
import cn.dandaner.tvadb.core.adb.AdbConnection
import cn.dandaner.tvadb.core.adb.AdbKey
import java.io.File
import java.util.Base64
import kotlin.system.exitProcess

private val KEY_FILE = File(System.getProperty("user.home"), ".config/tvadb/adbkey.pk8")

private fun key(): AdbKey {
    if (KEY_FILE.isFile) {
        return AdbKey.fromPkcs8(KEY_FILE.readBytes())
    }
    val generated = AdbKey.generate()
    KEY_FILE.parentFile.mkdirs()
    KEY_FILE.writeBytes(generated.pkcs8())
    return generated
}

private fun connect(address: String, timeoutMs: Int = 120_000): AdbConnection {
    val addr = AdbAddress.parse(address)
    return AdbConnection.connect(addr.host, addr.port, key(), timeoutMs) {
        println("等待设备确认授权：请在电视上点「允许 USB 调试」（勾上「一律允许」就不会再问）")
    }
}

fun main(args: Array<String>) {
    if (args.isEmpty()) {
        println(
            """
            用法：
              key                                 打印本机 CLI 的 adb 公钥
              probe <host[:port]>                 连接并读取设备型号
              shell <host[:port]> <命令…>         在设备上跑命令
              text <host[:port]> <文字>           往设备输入框打字（ASCII 走 input text）
              text --ime <host[:port]> <文字>     走 ADBKeyboard（支持中文）
              install <host[:port]> <apk> [--legacy]   安装 APK
            """.trimIndent()
        )
        return
    }
    try {
        when (args[0]) {
            "key" -> println(key().publicKeyString())
            "probe" -> connect(args[1]).use { connection ->
                println(connection.exec(
                    "getprop ro.product.manufacturer; getprop ro.product.model; " +
                        "getprop ro.build.version.release; settings get secure default_input_method",
                    30_000
                ).trim())
            }
            "shell" -> connect(args[1]).use { connection ->
                println(connection.exec(args.drop(2).joinToString(" "), 120_000).trim())
            }
            "text" -> {
                val ime = args[1] == "--ime"
                val address = if (ime) args[2] else args[1]
                val text = args.drop(if (ime) 3 else 2).joinToString(" ")
                connect(address).use { connection ->
                    val output = AdbText.send(connection, text, ime)
                    if (output.isNotEmpty()) println(output)
                    println("已发送：$text")
                }
            }
            "install" -> {
                val legacy = args.contains("--legacy")
                val apk = File(args[2])
                require(apk.isFile) { "找不到 APK：$apk" }
                connect(args[1], 300_000).use { connection ->
                    var lastPercent = -1
                    AdbInstall.install(
                        connection, apk.inputStream(), apk.length(), apk.name,
                        { percent ->
                            if (percent / 10 != lastPercent / 10) {
                                lastPercent = percent
                                println("进度 $percent%")
                            }
                        },
                        { stage -> println(stage) }
                    )
                    println("安装成功：${apk.name}")
                }
            }
            else -> {
                System.err.println("未知命令：${args[0]}")
                exitProcess(2)
            }
        }
    } catch (e: Exception) {
        System.err.println("失败：${e.message}")
        e.printStackTrace()
        exitProcess(1)
    }
}
