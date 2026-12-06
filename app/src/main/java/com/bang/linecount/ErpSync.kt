package com.bang.linecount

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 把计数上报到 ERP。
 *
 * 设计原则：网络永远不能影响计数本身。
 * - 上报在独立线程做，失败不阻塞、不弹窗
 * - 失败的报文进本地队列（最多 300 条），下次联网自动补发
 * - 只上报"当前累计数 + 本次增量"，ERP 那边以 count 为准做覆盖，重复上报也不会算错
 */
class ErpSync(private val app: Context) {

    /** 给界面看的文字状态 */
    @Volatile
    var status: String = "未配置 ERP"
        private set

    /** 待补发条数 */
    @Volatile
    var pending: Int = 0
        private set

    /** 状态变化回调，已切回主线程 */
    var onUpdate: ((String, Int) -> Unit)? = null

    private val lock = Any()
    private val queue = ArrayList<String>()
    private val sched = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "erp-sync").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())
    private var draining = false
    private var cfg: ErpCfg = Prefs.loadErp(app)

    init {
        loadQueue()
        refresh()
    }

    fun setConfig(c: ErpCfg) {
        cfg = c
        Prefs.saveErp(app, c)
        refresh()
    }

    fun currentConfig(): ErpCfg = cfg

    /** 计数变化时调用；自动上报关闭或未配置时只更新状态 */
    fun push(machine: String, count: Int, delta: Int, session: String) {
        if (!cfg.ready || !cfg.auto) {
            refresh()
            return
        }
        val o = JSONObject()
        o.put("machine", machine)
        o.put("count", count)
        o.put("delta", delta)
        o.put("session", session)
        o.put("ts", System.currentTimeMillis() / 1000)
        o.put("app", "linecount")
        o.put("ver", VERSION)
        enqueue(o.toString())
    }

    private fun enqueue(json: String) {
        synchronized(lock) {
            queue.add(json)
            while (queue.size > 300) queue.removeAt(0)
        }
        saveQueue()
        refresh()
        kick()
    }

    private fun kick() {
        synchronized(lock) {
            if (draining) return
            draining = true
        }
        sched.execute {
            try {
                drain()
            } catch (_: Throwable) {
            } finally {
                synchronized(lock) { draining = false }
            }
        }
    }

    private fun drain() {
        while (true) {
            val item = synchronized(lock) { queue.firstOrNull() } ?: return
            val c = cfg
            if (!c.ready) {
                refresh()
                return
            }
            if (postJson(c, item)) {
                synchronized(lock) { if (queue.isNotEmpty()) queue.removeAt(0) }
                saveQueue()
                publish("已同步 " + hhmm(), queue.size)
            } else {
                publish("上报失败，稍后重试", queue.size)
                sched.schedule({ kick() }, 8, TimeUnit.SECONDS)
                return
            }
        }
    }

    private fun refresh() {
        val text = when {
            !cfg.ready -> "未配置 ERP"
            !cfg.auto -> "自动上报已关闭"
            else -> if (queue.isEmpty()) "待上报" else "待补发 ${queue.size} 条"
        }
        publish(text, queue.size)
    }

    private fun publish(text: String, n: Int) {
        status = text
        pending = n
        val cb = onUpdate ?: return
        main.post { cb(text, n) }
    }

    private fun saveQueue() {
        val arr = JSONArray()
        synchronized(lock) { queue.forEach { arr.put(it) } }
        Prefs.putString(app, "erp_queue", arr.toString())
    }

    private fun loadQueue() {
        val raw = Prefs.getString(app, "erp_queue", "")
        if (raw.isBlank()) return
        try {
            val arr = JSONArray(raw)
            synchronized(lock) {
                queue.clear()
                for (i in 0 until arr.length()) queue.add(arr.getString(i))
            }
        } catch (_: Throwable) {
        }
    }

    fun shutdown() {
        try {
            sched.shutdownNow()
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val VERSION = "1.1.0"

        private fun hhmm(): String =
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

        /** 探活：只验证地址、密钥、网络是否通，不写数据 */
        fun probe(c: ErpCfg): String {
            if (!c.ready) return "请先填服务器地址和机器编号"
            val o = JSONObject()
            o.put("probe", true)
            o.put("machine", c.machine)
            return if (postJson(c, o.toString())) "连接成功" else "连接失败：检查地址 / 密钥 / 网络"
        }

        private fun postJson(c: ErpCfg, body: String): Boolean {
            var conn: HttpURLConnection? = null
            return try {
                val url = URL(c.url)
                conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setRequestProperty("Accept", "application/json")
                // 部分主机（Cloudflare）会拦无 UA 的请求
                conn.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) BangLineCount/1.1"
                )
                if (c.token.isNotBlank()) conn.setRequestProperty("X-Bang-Token", c.token)
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code in 200..299) {
                    val txt = conn.inputStream.bufferedReader().use { it.readText() }
                    txt.contains("\"ok\":true") || txt.contains("\"ok\": true")
                } else {
                    false
                }
            } catch (_: Throwable) {
                false
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
            }
        }
    }
}
