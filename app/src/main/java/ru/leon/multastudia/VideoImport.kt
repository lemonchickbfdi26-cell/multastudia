package ru.leon.multastudia

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Импорт видео: раскладываем ролик на картинки с той же скоростью кадров, что и у проекта,
 * и кладём каждую картинку в свой кадр (как «Импорт видео» во Флиппе, только без рекламы).
 */
object VideoImport {
    /** Больше кадров за раз не берём — иначе телефон долго думает и забивается память. */
    const val MAX_FRAMES = 300

    class Info(val durationMs: Long, val w: Int, val h: Int)

    fun probe(ctx: Context, uri: Uri): Info? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            val hasVideo = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
            if (hasVideo != null && hasVideo != "yes") return null
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = if (Build.VERSION.SDK_INT >= 17)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0 else 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            if (dur <= 0) null else Info(dur, w, h)
        } catch (e: Throwable) {
            null
        } finally {
            try { r.release() } catch (_: Throwable) {}
        }
    }

    /** Сколько кадров получится из куска длиной [lenMs] при [fps] кадрах в секунду. */
    fun frameCount(lenMs: Long, fps: Int): Int =
        (lenMs / 1000f * fps).roundToInt().coerceIn(1, MAX_FRAMES)

    /**
     * Достаёт картинки из видео в моменты [timesMs] и для каждой вызывает [onFrame]
     * с картинкой размером с мир проекта (видео стоит по центру холста).
     * [fill] = true — видео заполняет весь холст (края обрежутся), иначе вписывается целиком.
     */
    fun extract(
        ctx: Context, uri: Uri, p: Project, info: Info, timesMs: List<Long>, fill: Boolean,
        cancel: AtomicBoolean, onFrame: (Int, Bitmap) -> Unit
    ) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uri)
            val cw = p.canvasW.toFloat(); val ch = p.canvasH.toFloat()
            // до какого размера сразу уменьшать кадры видео (меньше памяти и быстрее)
            var tw = 0; var th = 0
            if (info.w > 0 && info.h > 0) {
                val s = if (fill) maxOf(cw / info.w, ch / info.h) else minOf(cw / info.w, ch / info.h)
                if (s < 1f) { tw = (info.w * s).roundToInt().coerceAtLeast(1); th = (info.h * s).roundToInt().coerceAtLeast(1) }
            }
            val world = Bitmap.createBitmap(p.worldW, p.worldH, Bitmap.Config.ARGB_8888)
            val c = Canvas(world)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            val cx = p.marginX + cw / 2f; val cy = p.marginY + ch / 2f
            var last: Bitmap? = null
            val maxUs = info.durationMs * 1000L
            for ((i, t) in timesMs.withIndex()) {
                if (cancel.get()) break
                val us = (t * 1000L).coerceIn(0L, maxOf(0L, maxUs - 1000L))
                val got = grab(r, us, tw, th)
                val src = got ?: last ?: continue
                if (got != null && last != null && last !== got) last.recycle()
                last = src
                val s = if (fill) maxOf(cw / src.width, ch / src.height) else minOf(cw / src.width, ch / src.height)
                val dw = src.width * s; val dh = src.height * s
                world.eraseColor(0)
                c.drawBitmap(src, null, RectF(cx - dw / 2f, cy - dh / 2f, cx + dw / 2f, cy + dh / 2f), paint)
                onFrame(i, world)
            }
            last?.recycle()
            world.recycle()
        } finally {
            try { r.release() } catch (_: Throwable) {}
        }
    }

    private fun grab(r: MediaMetadataRetriever, us: Long, tw: Int, th: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 27 && tw > 0 && th > 0) {
            try {
                r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, tw, th)?.let { return it }
            } catch (_: Throwable) {}
        }
        val exact = try { r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST) } catch (_: Throwable) { null }
        if (exact != null) return exact
        return try { r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) } catch (_: Throwable) { null }
    }
}
