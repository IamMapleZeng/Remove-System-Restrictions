package io.github.removesystemrestrictions

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.os.SystemClock
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.lang.reflect.Method
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 方案 B：在系统截屏保存阶段自动对截图进行反隐水印洗图与元数据清理。
 *
 * 作用进程：com.miui.screenshot / com.android.systemui
 * 处理步骤：
 * 1. 微缩放重采样（99.2% -> 原尺寸）破坏频域盲水印网格与 LSB 隐写；
 * 2. 内存 JPEG 有损二次压缩扰动（Q=88）破坏 DCT/DFT/DWT 频域盲水印；
 * 3. 分条带像素色阶微截断（近白 >=248 -> 255，近黑 <=7 -> 0）抹除纯色背景低透明度底纹，
 *    并对中间色调施加 ±1 微弱随机扰动；
 * 4. 清理 ExifInterface 中可能携带的追踪元信息字段。
 */
internal class ScreenshotSanitizerHooks(
    private val module: XposedModule,
    private val isFeatureEnabled: (Context, String) -> Boolean,
) {
    @Volatile
    private var installed = false

    @Volatile
    private var cachedEnabled: Boolean = false

    @Volatile
    private var lastRefreshElapsedMs: Long = 0L

    private val isSanitizing = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    private val currentApplicationMethod: Method? by lazy {
        runCatching {
            Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication").apply {
                isAccessible = true
            }
        }.getOrNull()
    }

    fun install(packageName: String) {
        if (installed) return
        installed = true

        hookBitmapCompress()
        hookExifSave()
        module.log(Log.INFO, TAG, "Screenshot sanitizer hooks registered for $packageName.")
    }

    private fun isEnabledFast(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - lastRefreshElapsedMs < CACHE_TTL_MS) {
            return cachedEnabled
        }
        val context = runCatching { currentApplicationMethod?.invoke(null) as? Context }.getOrNull()
            ?: return cachedEnabled
        lastRefreshElapsedMs = now
        val enabled = runCatching {
            isFeatureEnabled(context, SettingsProvider.KEY_SANITIZE_SCREENSHOT_WATERMARK)
        }.getOrDefault(cachedEnabled)
        cachedEnabled = enabled
        return enabled
    }

    private fun hookBitmapCompress() {
        runCatching {
            val compressMethod = Bitmap::class.java.getDeclaredMethod(
                "compress",
                Bitmap.CompressFormat::class.java,
                Int::class.javaPrimitiveType,
                OutputStream::class.java
            )
            module.hook(compressMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (isSanitizing.get() == true) {
                        return@intercept chain.proceed()
                    }
                    val bitmap = chain.thisObject as? Bitmap ?: return@intercept chain.proceed()
                    val format = chain.getArg(0) as? Bitmap.CompressFormat ?: return@intercept chain.proceed()
                    val quality = chain.getArg(1) as? Int ?: return@intercept chain.proceed()
                    val stream = chain.getArg(2) as? OutputStream ?: return@intercept chain.proceed()

                    if (bitmap.isRecycled || bitmap.width < MIN_SCREENSHOT_DIMENSION || bitmap.height < MIN_SCREENSHOT_DIMENSION) {
                        return@intercept chain.proceed()
                    }
                    if (!isEnabledFast()) {
                        return@intercept chain.proceed()
                    }

                    isSanitizing.set(true)
                    var sanitized: Bitmap? = null
                    try {
                        sanitized = sanitizeBitmap(bitmap)
                        if (sanitized != null) {
                            val effectiveQuality = if (format == Bitmap.CompressFormat.JPEG) {
                                quality.coerceIn(75, 90)
                            } else {
                                quality
                            }
                            val result = sanitized.compress(format, effectiveQuality, stream)
                            module.log(
                                Log.INFO,
                                TAG,
                                "Sanitized screenshot (${bitmap.width}x${bitmap.height}, format=$format)."
                            )
                            return@intercept result
                        }
                    } catch (t: Throwable) {
                        module.log(Log.WARN, TAG, "Screenshot sanitization failed, falling back to original.", t)
                    } finally {
                        if (sanitized != null && sanitized !== bitmap && !sanitized.isRecycled) {
                            sanitized.recycle()
                        }
                        isSanitizing.set(false)
                    }
                    chain.proceed()
                }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook Bitmap.compress: ${it.message}")
        }
    }

    private fun hookExifSave() {
        runCatching {
            val saveMethod = ExifInterface::class.java.getDeclaredMethod("saveAttributes")
            module.hook(saveMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    if (isEnabledFast()) {
                        val exif = chain.thisObject as? ExifInterface
                        if (exif != null) {
                            for (tag in STRIPPED_EXIF_TAGS) {
                                runCatching { exif.setAttribute(tag, null) }
                            }
                        }
                    }
                    chain.proceed()
                }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook ExifInterface.saveAttributes: ${it.message}")
        }
    }

    private fun sanitizeBitmap(source: Bitmap): Bitmap? {
        val width = source.width
        val height = source.height
        val pixelCount = width.toLong() * height.toLong()
        if (pixelCount <= 0L || pixelCount > MAX_FULL_PIPELINE_PIXELS) {
            return sanitizeLargeBitmap(source)
        }

        // 1. 微缩放重采样（99.2% -> 原尺寸）
        val downW = max(1, (width * MICRO_SCALE_FACTOR).roundToInt())
        val downH = max(1, (height * MICRO_SCALE_FACTOR).roundToInt())
        var downscaled: Bitmap? = null
        var rescaled: Bitmap? = null
        var jpegDecoded: Bitmap? = null
        try {
            downscaled = Bitmap.createScaledBitmap(source, downW, downH, true)
            rescaled = Bitmap.createScaledBitmap(downscaled, width, height, true)
            if (downscaled !== source && !downscaled.isRecycled) {
                downscaled.recycle()
                downscaled = null
            }

            // 2. 内存 JPEG Q=88 二次压缩扰动，破坏 DCT/DFT/DWT 盲水印
            val baos = ByteArrayOutputStream(width * height / 6)
            rescaled.compress(Bitmap.CompressFormat.JPEG, INTERMEDIATE_JPEG_QUALITY, baos)
            val jpegBytes = baos.toByteArray()
            if (rescaled !== source && !rescaled.isRecycled) {
                rescaled.recycle()
                rescaled = null
            }

            val opts = BitmapFactory.Options().apply {
                inMutable = true
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            jpegDecoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts)
                ?: return null

            // 3. 分条带色阶微截断 + 中间色调微弱噪点
            applyStripPixelSanitization(jpegDecoded)
            val output = jpegDecoded
            jpegDecoded = null
            return output
        } finally {
            if (downscaled != null && downscaled !== source && !downscaled.isRecycled) {
                downscaled.recycle()
            }
            if (rescaled != null && rescaled !== source && !rescaled.isRecycled) {
                rescaled.recycle()
            }
            if (jpegDecoded != null && jpegDecoded !== source && !jpegDecoded.isRecycled) {
                jpegDecoded.recycle()
            }
        }
    }

    /**
     * 超长截屏（>16MP）降级路径：仅做 JPEG 扰动以控制内存峰值，避免 OOM。
     */
    private fun sanitizeLargeBitmap(source: Bitmap): Bitmap? {
        val baos = ByteArrayOutputStream()
        source.compress(Bitmap.CompressFormat.JPEG, INTERMEDIATE_JPEG_QUALITY, baos)
        val bytes = baos.toByteArray()
        val opts = BitmapFactory.Options().apply {
            inMutable = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun applyStripPixelSanitization(bitmap: Bitmap) {
        val width = bitmap.width
        val height = bitmap.height
        val stripRows = STRIP_HEIGHT.coerceAtMost(height)
        val pixels = IntArray(width * stripRows)

        // 使用快速 xorshift32 伪随机数生成器，避免任何对象分配
        var seed = (System.nanoTime() xor (width.toLong() shl 16) xor height.toLong()).toInt()
        if (seed == 0) seed = 0x5DEECE66.toInt()

        var y = 0
        while (y < height) {
            val rows = (height - y).coerceAtMost(stripRows)
            bitmap.getPixels(pixels, 0, width, 0, y, width, rows)
            val count = width * rows
            for (i in 0 until count) {
                val argb = pixels[i]
                val a = (argb ushr 24) and 0xFF
                var r = (argb ushr 16) and 0xFF
                var g = (argb ushr 8) and 0xFF
                var b = argb and 0xFF

                if (r >= NEAR_WHITE_THRESHOLD && g >= NEAR_WHITE_THRESHOLD && b >= NEAR_WHITE_THRESHOLD) {
                    r = 255
                    g = 255
                    b = 255
                } else if (r <= NEAR_BLACK_THRESHOLD && g <= NEAR_BLACK_THRESHOLD && b <= NEAR_BLACK_THRESHOLD) {
                    r = 0
                    g = 0
                    b = 0
                } else {
                    seed = seed xor (seed shl 13)
                    seed = seed xor (seed ushr 17)
                    seed = seed xor (seed shl 5)
                    val delta = (seed and 0x3) - 1 // -1, 0, 1, or 2 -> clamp to -1..1
                    val jitter = when {
                        delta > 1 -> 0
                        else -> delta
                    }
                    if (jitter != 0) {
                        r = (r + jitter).coerceIn(0, 255)
                        g = (g + jitter).coerceIn(0, 255)
                        b = (b + jitter).coerceIn(0, 255)
                    }
                }
                pixels[i] = Color.argb(a, r, g, b)
            }
            bitmap.setPixels(pixels, 0, width, 0, y, width, rows)
            y += rows
        }
    }

    companion object {
        const val MIUI_SCREENSHOT = "com.miui.screenshot"
        const val SYSTEM_UI = "com.android.systemui"

        private const val TAG = "RemoveSystemRestrictions"
        private const val CACHE_TTL_MS = 3_000L
        private const val MIN_SCREENSHOT_DIMENSION = 400
        private const val MAX_FULL_PIPELINE_PIXELS = 16_000_000L
        private const val MICRO_SCALE_FACTOR = 0.992f
        private const val INTERMEDIATE_JPEG_QUALITY = 88
        private const val STRIP_HEIGHT = 64
        private const val NEAR_WHITE_THRESHOLD = 248
        private const val NEAR_BLACK_THRESHOLD = 7

        private val STRIPPED_EXIF_TAGS = arrayOf(
            ExifInterface.TAG_USER_COMMENT,
            ExifInterface.TAG_IMAGE_DESCRIPTION,
            ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_ARTIST,
            ExifInterface.TAG_COPYRIGHT,
            ExifInterface.TAG_MAKER_NOTE,
        )
    }
}
