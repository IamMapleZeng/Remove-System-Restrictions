package io.github.removesystemrestrictions

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method

/**
 * 方案 A：在目标应用渲染层直接禁用隐水印绘制。
 *
 * 1. 按类名特征拦截常见水印 View / Drawable / 悬浮层；
 * 2. 在第三方应用中拦截极低透明度（肉眼不可见区间）的 Canvas 文本、平铺 BitmapShader 和 Bitmap 水印绘制。
 */
internal class InvisibleWatermarkDisableHooks(
    private val module: XposedModule,
    private val isFeatureEnabled: (Context, String) -> Boolean,
) {
    @Volatile
    private var cachedEnabled: Boolean = false

    @Volatile
    private var lastRefreshElapsedMs: Long = 0L

    @Volatile
    private var installed = false

    private val currentApplicationMethod: Method? by lazy {
        runCatching {
            Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication").apply {
                isAccessible = true
            }
        }.getOrNull()
    }

    fun install(packageName: String, includeCanvasHeuristics: Boolean) {
        if (installed) return
        installed = true

        hookWatermarkViews()
        hookWatermarkDrawables()
        hookWindowOverlays()
        if (includeCanvasHeuristics) {
            hookLowAlphaCanvasDraws()
        }
        module.log(
            Log.INFO,
            TAG,
            "Invisible watermark disable hooks registered for $packageName (canvasHeuristics=$includeCanvasHeuristics)."
        )
    }

    private fun isEnabledFast(hintContext: Context? = null): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - lastRefreshElapsedMs < CACHE_TTL_MS) {
            return cachedEnabled
        }
        val context = hintContext ?: resolveApplicationContext() ?: return cachedEnabled
        lastRefreshElapsedMs = now
        val enabled = runCatching {
            isFeatureEnabled(context, SettingsProvider.KEY_DISABLE_INVISIBLE_WATERMARK)
        }.getOrDefault(cachedEnabled)
        cachedEnabled = enabled
        return enabled
    }

    private fun resolveApplicationContext(): Context? {
        return runCatching {
            currentApplicationMethod?.invoke(null) as? Context
        }.getOrNull()
    }

    private fun isWatermarkClassName(name: String?): Boolean {
        if (name.isNullOrEmpty()) return false
        val lower = name.lowercase()
        for (token in WATERMARK_NAME_TOKENS) {
            if (lower.contains(token)) return true
        }
        return false
    }

    private fun isLikelyWatermarkView(view: View): Boolean {
        if (!isWatermarkClassName(view.javaClass.name)) return false
        return !view.isClickable && !view.isFocusable
    }

    private fun hookWatermarkViews() {
        runCatching {
            val addViewMethod = ViewGroup::class.java.getDeclaredMethod(
                "addView",
                View::class.java,
                Int::class.javaPrimitiveType,
                ViewGroup.LayoutParams::class.java
            )
            module.hook(addViewMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val child = chain.getArg(0) as? View
                    if (child != null && isLikelyWatermarkView(child) && isEnabledFast(child.context)) {
                        child.visibility = View.GONE
                        child.alpha = 0f
                        module.log(Log.INFO, TAG, "Suppressed watermark view: ${child.javaClass.name}")
                        return@intercept null
                    }
                    chain.proceed()
                }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook ViewGroup.addView: ${it.message}")
        }
    }

    private fun hookWatermarkDrawables() {
        val drawableMethods = listOf("setBackground", "setForeground")
        for (methodName in drawableMethods) {
            runCatching {
                val method = View::class.java.getDeclaredMethod(methodName, Drawable::class.java)
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val drawable = chain.getArg(0) as? Drawable
                        val view = chain.thisObject as? View
                        if (drawable != null && isWatermarkClassName(drawable.javaClass.name) && isEnabledFast(view?.context)) {
                            module.log(Log.INFO, TAG, "Blocked watermark drawable via $methodName: ${drawable.javaClass.name}")
                            return@intercept null
                        }
                        chain.proceed()
                    }
            }.onFailure {
                module.log(Log.WARN, TAG, "Failed to hook View.$methodName: ${it.message}")
            }
        }
    }

    private fun hookWindowOverlays() {
        runCatching {
            val wmImpl = Class.forName("android.view.WindowManagerImpl")
            val addView = wmImpl.getDeclaredMethod(
                "addView",
                View::class.java,
                ViewGroup.LayoutParams::class.java
            )
            module.hook(addView)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val view = chain.getArg(0) as? View
                    if (view != null && isLikelyWatermarkView(view) && isEnabledFast(view.context)) {
                        view.visibility = View.GONE
                        view.alpha = 0f
                        module.log(Log.INFO, TAG, "Suppressed floating watermark window: ${view.javaClass.name}")
                        return@intercept null
                    }
                    chain.proceed()
                }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook WindowManagerImpl.addView: ${it.message}")
        }
    }

    private fun hookLowAlphaCanvasDraws() {
        // 1. Canvas.drawText 系列：拦截极低透明度文字（alpha 1..15，约 0.4%~5.9%）
        val textMethods = listOf(
            arrayOf(String::class.java, Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Paint::class.java),
            arrayOf(String::class.java, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Paint::class.java),
            arrayOf(CharSequence::class.java, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Paint::class.java),
            arrayOf(CharArray::class.java, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Paint::class.java),
        )
        for (params in textMethods) {
            runCatching {
                val method = Canvas::class.java.getDeclaredMethod("drawText", *params)
                val paintIndex = params.size - 1
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val paint = chain.getArg(paintIndex) as? Paint
                        if (paint != null && paint.alpha in 1..MAX_INVISIBLE_TEXT_ALPHA && isEnabledFast()) {
                            return@intercept null
                        }
                        chain.proceed()
                    }
            }.onFailure {
                module.log(Log.WARN, TAG, "Failed to hook Canvas.drawText: ${it.message}")
            }
        }

        // 2. Canvas.drawTextOnPath
        runCatching {
            val method = Canvas::class.java.getDeclaredMethod(
                "drawTextOnPath",
                String::class.java,
                Path::class.java,
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Paint::class.java
            )
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val paint = chain.getArg(4) as? Paint
                    if (paint != null && paint.alpha in 1..MAX_INVISIBLE_TEXT_ALPHA && isEnabledFast()) {
                        return@intercept null
                    }
                    chain.proceed()
                }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook Canvas.drawTextOnPath: ${it.message}")
        }

        // 3. Canvas.drawRect / drawPaint 使用极低透明度平铺 BitmapShader 的隐水印
        runCatching {
            val method = Canvas::class.java.getDeclaredMethod(
                "drawRect",
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Paint::class.java
            )
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val paint = chain.getArg(4) as? Paint
                    if (paint != null && paint.shader is BitmapShader &&
                        paint.alpha in 1..MAX_INVISIBLE_TEXT_ALPHA && isEnabledFast()
                    ) {
                        return@intercept null
                    }
                    chain.proceed()
                }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook Canvas.drawRect: ${it.message}")
        }

        runCatching {
            val method = Canvas::class.java.getDeclaredMethod("drawPaint", Paint::class.java)
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val paint = chain.getArg(0) as? Paint
                    if (paint != null && paint.shader is BitmapShader &&
                        paint.alpha in 1..MAX_INVISIBLE_TEXT_ALPHA && isEnabledFast()
                    ) {
                        return@intercept null
                    }
                    chain.proceed()
                }
        }.onFailure {
            module.log(Log.WARN, TAG, "Failed to hook Canvas.drawPaint: ${it.message}")
        }

        // 4. Canvas.drawBitmap 使用极低透明度 Paint 叠加离屏水印位图
        val bitmapMethods = listOf(
            arrayOf(Bitmap::class.java, Float::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!, Paint::class.java),
            arrayOf(Bitmap::class.java, Rect::class.java, Rect::class.java, Paint::class.java),
            arrayOf(Bitmap::class.java, Matrix::class.java, Paint::class.java),
        )
        for (params in bitmapMethods) {
            runCatching {
                val method = Canvas::class.java.getDeclaredMethod("drawBitmap", *params)
                val paintIndex = params.size - 1
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val paint = chain.getArg(paintIndex) as? Paint
                        if (paint != null && paint.alpha in 1..MAX_INVISIBLE_BITMAP_ALPHA && isEnabledFast()) {
                            return@intercept null
                        }
                        chain.proceed()
                    }
            }.onFailure {
                module.log(Log.WARN, TAG, "Failed to hook Canvas.drawBitmap: ${it.message}")
            }
        }
    }

    private companion object {
        const val TAG = "RemoveSystemRestrictions"
        const val CACHE_TTL_MS = 3_000L
        const val MAX_INVISIBLE_TEXT_ALPHA = 15
        const val MAX_INVISIBLE_BITMAP_ALPHA = 12
        val WATERMARK_NAME_TOKENS = arrayOf(
            "watermark",
            "water_mark",
            "blindmark",
            "blind_mark",
            "antileak",
            "anti_leak",
            "screenmark",
            "tracemark",
            "traceview",
            "securitymark",
        )
    }
}
