package com.bang.linecount

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 远程广告位。数据源 https://cjianbang.xyz/bang/feed.php
 * 服务端有 Cloudflare 校验，必须带正常 UA；纯原生实现，失败静默降级。
 */
private const val FEED_URL = "https://cjianbang.xyz/bang/feed.php"
private const val UA = "Mozilla/5.0 (Linux; Android 13; BangLine) AppleWebKit/537.36 " +
    "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

data class BangAdItem(val id: String, val title: String, val image: String, val link: String)

object BangRemote {
    @Volatile
    private var cached: List<BangAdItem>? = null

    private fun open(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept", "*/*")
        return conn
    }

    fun fetch(): List<BangAdItem> {
        cached?.let { return it }
        val conn = try { open(FEED_URL) } catch (_: Exception) { return emptyList() }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return emptyList()
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(text)
            val arr = root.optJSONArray("ads")
            val out = ArrayList<BangAdItem>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val image = o.optString("image", "")
                    if (image.isBlank()) continue
                    out.add(
                        BangAdItem(
                            id = o.optString("id", ""),
                            title = o.optString("title", ""),
                            image = image,
                            link = o.optString("link", "")
                        )
                    )
                }
            }
            cached = out
            out
        } catch (_: Exception) {
            emptyList()
        } finally {
            try { conn.disconnect() } catch (_: Exception) { }
        }
    }

    fun loadBitmap(url: String): Bitmap? {
        if (url.isBlank()) return null
        val conn = try { open(url) } catch (_: Exception) { return null }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            conn.inputStream.use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) {
            null
        } finally {
            try { conn.disconnect() } catch (_: Exception) { }
        }
    }

    fun hit(id: String) {
        Thread {
            val conn = try { open("$FEED_URL?t=hit&id=$id") } catch (_: Exception) { return@Thread }
            try { conn.responseCode } catch (_: Exception) { } finally {
                try { conn.disconnect() } catch (_: Exception) { }
            }
        }.start()
    }
}

/** 暂停时显示的广告横幅。没广告就什么都不画，不占位。 */
@Composable
fun BangAdBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var ad by remember { mutableStateOf<BangAdItem?>(null) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(Unit) {
        val list = withContext(Dispatchers.IO) { runCatching { BangRemote.fetch() }.getOrNull() }
        val first = list?.firstOrNull() ?: return@LaunchedEffect
        ad = first
        bitmap = withContext(Dispatchers.IO) { runCatching { BangRemote.loadBitmap(first.image) }.getOrNull() }
    }

    val item = ad
    val bmp = bitmap
    if (item != null && bmp != null) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .clickable {
                    BangRemote.hit(item.id)
                    if (item.link.isNotBlank()) {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.link)))
                        } catch (_: Exception) { }
                    }
                },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = item.title.ifBlank { "广告" },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(84.dp)
            )
        }
    }
}
