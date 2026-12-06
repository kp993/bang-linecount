package com.bang.linecount

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlin.math.max

/**
 * 相机分析线程：
 * 1. 只取 Y 平面（亮度）当作灰度图，省掉一次色彩转换
 * 2. 缩到长边 160 像素，检测足够用，CPU 压力极小
 * 3. 按 rotationDegrees 旋转，保证框和虚拟线的方向与预览画面一致
 * 4. 检测 → 跟踪 → 越线计数，把快照丢给 UI
 */
class CounterAnalyzer(
    private val cfg: EngineConfig,
    private val onSnapshot: (Snapshot) -> Unit,
    private val onCount: (Int) -> Unit = {}
) : ImageAnalysis.Analyzer {

    private val detector = MotionDetector()
    private val tracker = Tracker()
    private val counter = LineCounter()

    private var grayBuf = ByteArray(0)
    private var smallBuf = ByteArray(0)
    private var rotBuf = ByteArray(0)

    private var frames = 0
    private var fpsT0 = System.currentTimeMillis()
    private var fps = 0
    private var last = Snapshot(emptyList(), 0, 0, 0)
    private var lastCount = 0

    override fun analyze(image: ImageProxy) {
        try {
            if (cfg.resetRequested) {
                cfg.resetRequested = false
                detector.reset()
                tracker.reset()
                counter.reset()
                frames = 0
                fpsT0 = System.currentTimeMillis()
                lastCount = 0
                last = Snapshot(emptyList(), 0, fps, 0)
                onSnapshot(last)
                return
            }
            // 手动修正即使暂停时也要生效
            val adj = cfg.adjustRequested
            if (adj != 0) {
                cfg.adjustRequested = 0
                counter.adjust(adj)
                lastCount = counter.total
                last = last.copy(count = counter.total)
                onSnapshot(last)
                onCount(counter.total)
            }
            if (!cfg.running) return

            val fw = image.width
            val fh = image.height
            if (fw <= 0 || fh <= 0) return

            val needed = fw * fh
            if (grayBuf.size < needed) grayBuf = ByteArray(needed)
            readGray(image, grayBuf, fw, fh)

            val scale = 160f / max(fw, fh)
            val gw = max(16, (fw * scale).toInt())
            val gh = max(16, (fh * scale).toInt())
            if (smallBuf.size < gw * gh) smallBuf = ByteArray(gw * gh)
            for (y in 0 until gh) {
                val src = (y * fh / gh) * fw
                val dst = y * gw
                for (x in 0 until gw) {
                    smallBuf[dst + x] = grayBuf[src + x * fw / gw]
                }
            }

            val rotated = rotate(smallBuf, gw, gh, image.imageInfo.rotationDegrees)
            val minArea = (rotated.second * rotated.third * cfg.minArea).toInt().coerceAtLeast(6)
            val boxes = detector.detect(rotated.first, rotated.second, rotated.third, cfg.threshold, minArea)
            val tracks = tracker.update(boxes)
            counter.step(tracks, cfg.dir, cfg.linePos, System.currentTimeMillis())

            frames++
            val now = System.currentTimeMillis()
            if (now - fpsT0 >= 1000) {
                fps = (frames * 1000L / (now - fpsT0)).toInt().coerceAtLeast(0)
                frames = 0
                fpsT0 = now
            }

            val views = tracks.map { TrackView(it.id, it.box.x, it.box.y, it.box.w, it.box.h) }
            last = Snapshot(views, counter.total, fps, views.size)
            onSnapshot(last)
            if (counter.total != lastCount) {
                lastCount = counter.total
                onCount(counter.total)
            }
        } catch (_: Throwable) {
            // 单帧异常不能让分析循环中断
        } finally {
            try {
                image.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun readGray(image: ImageProxy, out: ByteArray, w: Int, h: Int) {
        val plane = image.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        for (y in 0 until h) {
            val base = y * rowStride
            val o = y * w
            if (pixelStride == 1) {
                if (base + w > buf.limit()) break
                buf.position(base)
                buf.get(out, o, w)
            } else {
                for (x in 0 until w) {
                    val idx = base + x * pixelStride
                    if (idx >= buf.limit()) break
                    out[o + x] = buf.get(idx)
                }
            }
        }
    }

    private fun rotate(src: ByteArray, w: Int, h: Int, deg: Int): Triple<ByteArray, Int, Int> {
        return when (deg) {
            90 -> {
                val nw = h
                val nh = w
                if (rotBuf.size < nw * nh) rotBuf = ByteArray(nw * nh)
                for (y in 0 until h) {
                    val s = y * w
                    for (x in 0 until w) {
                        rotBuf[x * nw + (h - 1 - y)] = src[s + x]
                    }
                }
                Triple(rotBuf, nw, nh)
            }
            180 -> {
                if (rotBuf.size < w * h) rotBuf = ByteArray(w * h)
                for (y in 0 until h) {
                    val s = y * w
                    for (x in 0 until w) {
                        rotBuf[(h - 1 - y) * w + (w - 1 - x)] = src[s + x]
                    }
                }
                Triple(rotBuf, w, h)
            }
            270 -> {
                val nw = h
                val nh = w
                if (rotBuf.size < nw * nh) rotBuf = ByteArray(nw * nh)
                for (y in 0 until h) {
                    val s = y * w
                    for (x in 0 until w) {
                        rotBuf[(w - 1 - x) * nw + y] = src[s + x]
                    }
                }
                Triple(rotBuf, nw, nh)
            }
            else -> Triple(src, w, h)
        }
    }
}
