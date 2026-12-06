package com.bang.linecount

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Size
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.Executors

private val BG = Color(0xFF0B1F19)
private val PANEL = Color(0xE60B1F19)
private val MINT = Color(0xFF5DCAA5)
private val GOLD = Color(0xFFEFBF57)
private val MUTED = Color(0xFF8FB3A4)
private val SOFT = Color(0xFFB9D9CC)
private val WARN = Color(0xFFE08B6B)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            BangTheme {
                CounterScreen()
            }
        }
    }
}

@Composable
fun BangTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF2E8B6F),
            onPrimary = Color(0xFF06140F),
            background = BG,
            surface = Color(0xFF123A2F),
            onSurface = Color(0xFFE8F5EE),
            surfaceVariant = Color(0xFF17453A),
            onSurfaceVariant = SOFT
        ),
        content = content
    )
}

private fun newSession(): String = UUID.randomUUID().toString().take(8)

private fun buzz(ctx: Context) {
    try {
        val effect = VibrationEffect.createOneShot(35, 170)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = ctx.getSystemService(VibratorManager::class.java)
            vm?.defaultVibrator?.vibrate(effect)
        } else {
            @Suppress("DEPRECATION")
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(effect)
        }
    } catch (_: Throwable) {
    }
}

@Composable
fun CounterScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val cfg = remember { EngineConfig() }
    val snapFlow = remember { MutableStateFlow(Snapshot(emptyList(), 0, 0, 0)) }
    val erp = remember { ErpSync(context) }
    val tone = remember {
        runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70) }.getOrNull()
    }

    val analyzer = remember {
        CounterAnalyzer(cfg, onSnapshot = { s -> snapFlow.value = s })
    }
    val snap by snapFlow.collectAsState()

    // ---- 本地设置（重启后保持） ----
    var erpCfg by remember { mutableStateOf(Prefs.loadErp(context)) }
    var dir by remember {
        mutableStateOf(
            runCatching { Dir.valueOf(Prefs.getString(context, "dir", Dir.DOWN.name)) }
                .getOrDefault(Dir.DOWN)
        )
    }
    var linePos by remember { mutableStateOf(Prefs.getFloat(context, "linePos", 0.5f)) }
    var threshold by remember { mutableStateOf(Prefs.getFloat(context, "threshold", 26f)) }
    var minArea by remember { mutableStateOf(Prefs.getFloat(context, "minArea", 0.003f)) }
    var sound by remember { mutableStateOf(Prefs.getBool(context, "sound", false)) }

    var running by remember { mutableStateOf(true) }
    var showPanel by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(erp.status) }
    var pendingN by remember { mutableStateOf(erp.pending) }

    var session by remember { mutableStateOf(newSession()) }
    var reported by remember { mutableStateOf(0) }
    var prevCount by remember { mutableStateOf(0) }

    DisposableEffect(Unit) {
        erp.onUpdate = { s, n ->
            status = s
            pendingN = n
        }
        onDispose {
            erp.onUpdate = null
            erp.shutdown()
            try {
                tone?.release()
            } catch (_: Throwable) {
            }
        }
    }

    SideEffect {
        cfg.dir = dir
        cfg.linePos = linePos
        cfg.threshold = threshold.toInt()
        cfg.minArea = minArea
        cfg.running = running
    }

    // 计数变化 → 震动/提示音 + 防抖后上报
    LaunchedEffect(snap.count) {
        if (snap.count > prevCount) {
            buzz(context)
            if (sound) {
                try {
                    tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 70)
                } catch (_: Throwable) {
                }
            }
        }
        prevCount = snap.count
        if (snap.count == reported) return@LaunchedEffect
        delay(1200)
        val delta = snap.count - reported
        erp.push(erpCfg.machine, snap.count, delta, session)
        reported = snap.count
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val askPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
    }
    LaunchedEffect(Unit) {
        if (!granted) askPerm.launch(Manifest.permission.CAMERA)
    }

    DisposableEffect(granted) {
        if (!granted) return@DisposableEffect onDispose { }
        val executor = Executors.newSingleThreadExecutor()
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val preview = Preview.Builder().build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(640, 480),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                )
                            )
                            .build()
                    )
                    .build()
                analysis.setAnalyzer(executor, analyzer)
                p.unbindAll()
                p.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
            } catch (_: Throwable) {
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            try {
                provider?.unbindAll()
            } catch (_: Throwable) {
            }
            executor.shutdown()
        }
    }

    Box(Modifier.fillMaxSize().background(BG)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            for (b in snap.boxes) {
                drawRect(
                    color = MINT,
                    topLeft = Offset(b.x * w, b.y * h),
                    size = ComposeSize(b.w * w, b.h * h),
                    style = Stroke(width = 2.5f)
                )
            }
            if (dir == Dir.DOWN || dir == Dir.UP) {
                val y = linePos * h
                drawLine(GOLD, Offset(0f, y), Offset(w, y), strokeWidth = 3f)
            } else {
                val x = linePos * w
                drawLine(GOLD, Offset(x, 0f), Offset(x, h), strokeWidth = 3f)
            }
        }

        if (!granted) {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("需要相机权限才能计数", color = SOFT, fontSize = 14.sp)
                TextButton(onClick = { askPerm.launch(Manifest.permission.CAMERA) }) {
                    Text("去授权", color = GOLD)
                }
            }
        }

        // ---- 顶部计数 ----
        Column(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(color = Color(0xCC0B1F19), shape = RoundedCornerShape(18.dp)) {
                Column(
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("已计数", fontSize = 12.sp, color = SOFT)
                    Text(
                        "${snap.count}",
                        fontSize = 46.sp,
                        fontWeight = FontWeight.Medium,
                        color = GOLD
                    )
                    Text("框内 ${snap.objects} · ${snap.fps} fps", fontSize = 11.sp, color = MUTED)
                }
            }
            Spacer(Modifier.height(6.dp))
            Surface(color = Color(0x990B1F19), shape = RoundedCornerShape(10.dp)) {
                val (label, color) = when {
                    status.startsWith("已同步") -> status to MINT
                    status.contains("失败") -> status to WARN
                    status.startsWith("未配置") -> "未连接 ERP" to MUTED
                    else -> status to SOFT
                }
                Text(
                    text = label,
                    fontSize = 11.sp,
                    color = color,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }
        }

        // ---- 右侧快捷按钮 ----
        Column(
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            RoundAction("设置") { showSettings = true }
            RoundAction("+1", size = 46, accent = true) { cfg.adjustRequested = 1 }
            RoundAction("−1") { cfg.adjustRequested = -1 }
        }

        // ---- 底部控制 ----
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(PANEL)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (showPanel) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Dir.entries.forEach { d ->
                        TextButton(
                            onClick = {
                                dir = d
                                Prefs.putString(context, "dir", d.name)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                d.label,
                                fontSize = 12.sp,
                                color = if (dir == d) GOLD else MUTED
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("线位", fontSize = 12.sp, color = SOFT)
                    Slider(
                        value = linePos,
                        onValueChange = { linePos = it },
                        onValueChangeFinished = {
                            Prefs.putFloat(context, "linePos", linePos)
                        },
                        valueRange = 0.15f..0.85f,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("灵敏度", fontSize = 12.sp, color = SOFT)
                    Slider(
                        value = threshold,
                        onValueChange = { threshold = it },
                        onValueChangeFinished = {
                            Prefs.putFloat(context, "threshold", threshold)
                        },
                        valueRange = 8f..80f,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        running = !running
                        if (!running) {
                            // 暂停时把当前值立刻报一次，不等防抖
                            val delta = snap.count - reported
                            erp.push(erpCfg.machine, snap.count, delta, session)
                            reported = snap.count
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (running) "暂停" else "继续", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = {
                        val old = snap.count
                        if (old > 0) {
                            erp.push(erpCfg.machine, old, 0, session)
                        }
                        cfg.resetRequested = true
                        session = newSession()
                        reported = 0
                        prevCount = 0
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("清零", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = { showPanel = !showPanel },
                    modifier = Modifier.weight(0.9f)
                ) {
                    Text(if (showPanel) "收起" else "调节", fontSize = 13.sp)
                }
            }
        }
    }

    if (showSettings) {
        SettingsDialog(
            initial = erpCfg,
            sound = sound,
            onSoundChange = {
                sound = it
                Prefs.putBool(context, "sound", it)
            },
            onDismiss = { showSettings = false },
            onSave = { c ->
                erpCfg = c
                erp.setConfig(c)
                showSettings = false
                if (c.ready) {
                    erp.push(c.machine, snap.count, snap.count - reported, session)
                    reported = snap.count
                }
            },
            onResetParams = {
                dir = Dir.DOWN
                linePos = 0.5f
                threshold = 26f
                minArea = 0.003f
                Prefs.putString(context, "dir", Dir.DOWN.name)
                Prefs.putFloat(context, "linePos", 0.5f)
                Prefs.putFloat(context, "threshold", 26f)
                Prefs.putFloat(context, "minArea", 0.003f)
            }
        )
    }
}

@Composable
private fun RoundAction(
    label: String,
    size: Int = 40,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(if (accent) Color(0xE62E8B6F) else Color(0x990B1F19))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            fontSize = if (label.length > 1) 12.sp else 13.sp,
            color = if (accent) Color(0xFF06140F) else SOFT
        )
    }
}

@Composable
private fun SettingsDialog(
    initial: ErpCfg,
    sound: Boolean,
    onSoundChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onSave: (ErpCfg) -> Unit,
    onResetParams: () -> Unit
) {
    var url by remember { mutableStateOf(initial.url) }
    var machine by remember { mutableStateOf(initial.machine) }
    var token by remember { mutableStateOf(initial.token) }
    var auto by remember { mutableStateOf(initial.auto) }
    var testMsg by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    ErpCfg(
                        url = url.trim(),
                        machine = machine.trim(),
                        token = token.trim(),
                        auto = auto
                    )
                )
            }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = MUTED) }
        },
        title = { Text("设置", fontSize = 16.sp) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("ERP 上报（不填也能正常计数）", fontSize = 12.sp, color = MUTED)
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("接收地址") },
                    placeholder = { Text("https://cjianbang.xyz/tube/count-api.php") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = machine,
                    onValueChange = { machine = it },
                    label = { Text("机器编号") },
                    placeholder = { Text("如 M01 / 3号线") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("密钥（可留空）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("自动上报", fontSize = 13.sp, color = SOFT, modifier = Modifier.weight(1f))
                    Switch(checked = auto, onCheckedChange = { auto = it })
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("计数提示音", fontSize = 13.sp, color = SOFT, modifier = Modifier.weight(1f))
                    Switch(checked = sound, onCheckedChange = onSoundChange)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            testing = true
                            testMsg = "测试中…"
                            val c = ErpCfg(url.trim(), machine.trim(), token.trim(), auto)
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { ErpSync.probe(c) }
                                testMsg = r
                                testing = false
                            }
                        },
                        enabled = !testing
                    ) { Text("测试连接", fontSize = 12.sp) }
                    OutlinedButton(onClick = onResetParams) {
                        Text("恢复默认参数", fontSize = 12.sp)
                    }
                }
                if (testMsg.isNotBlank()) {
                    Text(
                        testMsg,
                        fontSize = 12.sp,
                        color = if (testMsg.startsWith("连接成功")) MINT else WARN
                    )
                }
                Text(
                    "计数只保存在本机，配好地址后才会往 ERP 写；断网时先存本地，联网自动补发。",
                    fontSize = 11.sp,
                    color = MUTED
                )
            }
        }
    )
}
