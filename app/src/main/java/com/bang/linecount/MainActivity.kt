package com.bang.linecount

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executors

private val BG = Color(0xFF0B1F19)
private val PANEL = Color(0xE60B1F19)
private val MINT = Color(0xFF5DCAA5)
private val GOLD = Color(0xFFEFBF57)
private val MUTED = Color(0xFF8FB3A4)
private val SOFT = Color(0xFFB9D9CC)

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

@Composable
fun CounterScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val cfg = remember { EngineConfig() }
    val snapFlow = remember { MutableStateFlow(Snapshot(emptyList(), 0, 0, 0)) }
    val analyzer = remember { CounterAnalyzer(cfg) { s -> snapFlow.value = s } }
    val snap by snapFlow.collectAsState()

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

    var dir by remember { mutableStateOf(Dir.DOWN) }
    var linePos by remember { mutableStateOf(0.5f) }
    var threshold by remember { mutableStateOf(26f) }
    var minArea by remember { mutableStateOf(0.003f) }
    var running by remember { mutableStateOf(true) }

    SideEffect {
        cfg.dir = dir
        cfg.linePos = linePos
        cfg.threshold = threshold.toInt()
        cfg.minArea = minArea
        cfg.running = running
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

        Column(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(color = Color(0xCC0B1F19), shape = RoundedCornerShape(16.dp)) {
                Column(
                    modifier = Modifier.padding(horizontal = 26.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("已计数", fontSize = 12.sp, color = SOFT)
                    Text(
                        "${snap.count}",
                        fontSize = 42.sp,
                        fontWeight = FontWeight.Medium,
                        color = GOLD
                    )
                    Text("框内 ${snap.objects} · ${snap.fps} fps", fontSize = 11.sp, color = MUTED)
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(PANEL)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Dir.entries.forEach { d ->
                    TextButton(
                        onClick = { dir = d },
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
                    valueRange = 8f..80f,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { running = !running }, modifier = Modifier.weight(1f)) {
                    Text(if (running) "暂停" else "继续", fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = { cfg.resetRequested = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("清零", fontSize = 13.sp)
                }
            }
            if (!running) BangAdBanner()
        }
    }
}
