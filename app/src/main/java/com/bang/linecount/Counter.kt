package com.bang.linecount

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 越线方向：物体相对画面往哪个方向移动 */
enum class Dir(val label: String) {
    DOWN("向下"),
    UP("向上"),
    RIGHT("向右"),
    LEFT("向左")
}

/** 归一化坐标框（0..1），与预览画面同向 */
data class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
    val cx: Float get() = x + w * 0.5f
    val cy: Float get() = y + h * 0.5f
}

internal fun iou(a: Box, b: Box): Float {
    val ix = max(0f, min(a.x + a.w, b.x + b.w) - max(a.x, b.x))
    val iy = max(0f, min(a.y + a.h, b.y + b.h) - max(a.y, b.y))
    val inter = ix * iy
    val uni = a.w * a.h + b.w * b.h - inter
    return if (uni <= 0f) 0f else inter / uni
}

/**
 * 背景差分检测器：维护一张滑动平均背景，前景 = 与背景差异超过阈值的像素，
 * 再经形态学开闭运算 + 连通域标记得到物体框。
 *
 * 不依赖任何训练模型，任何形状的物体都能数——代价是要求机位固定、光照稳定。
 */
class MotionDetector {
    private var w = 0
    private var h = 0
    private var bg = FloatArray(0)
    private var mask = ByteArray(0)
    private var tmp = ByteArray(0)
    private var queue = IntArray(0)

    fun reset() {
        w = 0
        h = 0
        bg = FloatArray(0)
        mask = ByteArray(0)
        tmp = ByteArray(0)
        queue = IntArray(0)
    }

    fun detect(gray: ByteArray, gw: Int, gh: Int, threshold: Int, minArea: Int): List<Box> {
        if (gw != w || gh != h) {
            w = gw
            h = gh
            val n = gw * gh
            bg = FloatArray(n)
            mask = ByteArray(n)
            tmp = ByteArray(n)
            queue = IntArray(n)
            for (i in 0 until n) bg[i] = (gray[i].toInt() and 0xFF).toFloat()
            return emptyList()
        }
        val n = w * h
        for (i in 0 until n) {
            val g = gray[i].toInt() and 0xFF
            mask[i] = if (abs(g - bg[i].toInt()) > threshold) 1 else 0
        }
        for (i in 0 until n) {
            val g = (gray[i].toInt() and 0xFF).toFloat()
            val a = if (mask[i].toInt() == 1) 0.002f else 0.06f
            bg[i] += (g - bg[i]) * a
        }
        erode(mask, tmp, w, h)
        dilate(tmp, mask, w, h)
        dilate(mask, tmp, w, h)
        erode(tmp, mask, w, h)

        val boxes = ArrayList<Box>()
        for (start in 0 until n) {
            if (mask[start].toInt() != 1) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            mask[start] = 2
            var minX = w
            var maxX = 0
            var minY = h
            var maxY = 0
            var area = 0
            while (head < tail) {
                val p = queue[head++]
                val px = p % w
                val py = p / w
                area++
                if (px < minX) minX = px
                if (px > maxX) maxX = px
                if (py < minY) minY = py
                if (py > maxY) maxY = py
                if (px > 0) {
                    val q = p - 1
                    if (mask[q].toInt() == 1) { mask[q] = 2; queue[tail++] = q }
                }
                if (px < w - 1) {
                    val q = p + 1
                    if (mask[q].toInt() == 1) { mask[q] = 2; queue[tail++] = q }
                }
                if (py > 0) {
                    val q = p - w
                    if (mask[q].toInt() == 1) { mask[q] = 2; queue[tail++] = q }
                }
                if (py < h - 1) {
                    val q = p + w
                    if (mask[q].toInt() == 1) { mask[q] = 2; queue[tail++] = q }
                }
            }
            if (area < minArea) continue
            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            if (bw < 3 || bh < 3) continue
            boxes.add(
                Box(
                    minX.toFloat() / w,
                    minY.toFloat() / h,
                    bw.toFloat() / w,
                    bh.toFloat() / h
                )
            )
        }
        return boxes
    }

    private fun erode(src: ByteArray, dst: ByteArray, w: Int, h: Int) {
        dst.fill(0)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                dst[i] = if (src[i].toInt() == 1 && src[i - 1].toInt() == 1 &&
                    src[i + 1].toInt() == 1 && src[i - w].toInt() == 1 && src[i + w].toInt() == 1
                ) 1 else 0
            }
        }
    }

    private fun dilate(src: ByteArray, dst: ByteArray, w: Int, h: Int) {
        dst.fill(0)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                if (src[i].toInt() == 1 || src[i - 1].toInt() == 1 || src[i + 1].toInt() == 1 ||
                    src[i - w].toInt() == 1 || src[i + w].toInt() == 1
                ) dst[i] = 1
            }
        }
    }
}

/** 一个被跟踪的目标 */
class Track(val id: Int, var box: Box) {
    var missed = 0
    var age = 0
    var counted = false
    var prevCx: Float = box.cx
    var prevCy: Float = box.cy
}

/**
 * 极简 IoU 跟踪器：按 IoU 贪心匹配上一帧的轨迹，匹配不上就新建 ID，
 * 连续多帧匹配不上才删除。比 ByteTrack 简单，但传送带这种匀速单向场景足够用。
 */
class Tracker(private val maxMissed: Int = 8, private val iouThreshold: Float = 0.15f) {
    private val tracks = ArrayList<Track>()
    private var nextId = 1

    fun reset() {
        tracks.clear()
        nextId = 1
    }

    fun update(boxes: List<Box>): List<Track> {
        val usedBox = BooleanArray(boxes.size)
        val usedTrack = BooleanArray(tracks.size)
        val pairs = ArrayList<IntArray>()
        for (ti in tracks.indices) {
            for (bi in boxes.indices) {
                val v = iou(tracks[ti].box, boxes[bi])
                if (v >= iouThreshold) {
                    pairs.add(intArrayOf(ti, bi, (v * 10000).toInt()))
                }
            }
        }
        pairs.sortByDescending { it[2] }
        for (p in pairs) {
            val ti = p[0]
            val bi = p[1]
            if (usedTrack[ti] || usedBox[bi]) continue
            usedTrack[ti] = true
            usedBox[bi] = true
            val t = tracks[ti]
            t.prevCx = t.box.cx
            t.prevCy = t.box.cy
            t.box = boxes[bi]
            t.missed = 0
            t.age++
        }
        for (ti in tracks.indices) {
            if (!usedTrack[ti]) tracks[ti].missed++
        }
        tracks.removeAll { it.missed > maxMissed }
        for (bi in boxes.indices) {
            if (!usedBox[bi]) tracks.add(Track(nextId++, boxes[bi]))
        }
        return tracks
    }
}

/**
 * 越线计数：同一个 ID 只计一次，避免在线上抖动反复计数。
 *
 * 另外做一层"重识别去重"：跟踪 ID 偶尔会断（遮挡、漏检），物体重新出现时会被
 * 分配新 ID，于是同一个物体被数两遍。这里记住最近 1.2 秒内刚计过的位置，
 * 如果新轨迹出现在那附近，就认为它是同一个物体，只标记不累加。
 */
class LineCounter {
    var total = 0
        private set

    /** 最近计数的位置：cx, cy, 时间戳 */
    private val recent = ArrayList<FloatArray>()

    fun reset() {
        total = 0
        recent.clear()
    }

    /** 手动修正，允许减到 0 但不为负 */
    fun adjust(delta: Int) {
        total = (total + delta).coerceAtLeast(0)
    }

    fun step(tracks: List<Track>, dir: Dir, pos: Float, now: Long) {
        recent.removeAll { now - it[2] > 1200f }
        for (t in tracks) {
            if (t.counted) continue
            // 刚出现的轨迹先观察一帧，滤掉噪点
            if (t.age < 1) continue
            val px = t.prevCx
            val py = t.prevCy
            val cx = t.box.cx
            val cy = t.box.cy
            val crossed = when (dir) {
                Dir.DOWN -> py < pos && cy >= pos
                Dir.UP -> py > pos && cy <= pos
                Dir.RIGHT -> px < pos && cx >= pos
                Dir.LEFT -> px > pos && cx <= pos
            }
            if (!crossed) continue
            t.counted = true
            val dup = recent.any { abs(it[0] - cx) < 0.06f && abs(it[1] - cy) < 0.06f }
            if (dup) continue
            total++
            recent.add(floatArrayOf(cx, cy, now.toFloat()))
        }
    }
}

/** 分析线程与 UI 线程共享的可变配置 */
class EngineConfig {
    @Volatile var dir: Dir = Dir.DOWN
    @Volatile var linePos: Float = 0.5f
    @Volatile var threshold: Int = 26
    @Volatile var minArea: Float = 0.003f
    @Volatile var running: Boolean = true
    @Volatile var resetRequested: Boolean = false

    /** 手动修正：待处理的正负增量，分析线程取走后清零 */
    @Volatile var adjustRequested: Int = 0
}

data class TrackView(val id: Int, val x: Float, val y: Float, val w: Float, val h: Float)

data class Snapshot(
    val boxes: List<TrackView>,
    val count: Int,
    val fps: Int,
    val objects: Int
)
