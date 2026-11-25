package io.github.removesystemrestrictions

import android.content.ContentProvider
import android.content.Context
import android.os.Bundle
import android.os.Message
import android.os.Messenger
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Modifier
import java.security.MessageDigest
import java.util.zip.ZipFile

internal class NameComplianceHooks(
    private val module: XposedModule,
    private val enabled: (Context, String) -> Boolean,
) {
    fun install(loader: ClassLoader, apkPath: String) {
        if (!matchesDex(apkPath)) {
            module.log(Log.WARN, TAG, "Unsupported permission manager DEX. Background name hooks skipped.")
            return
        }
        val provider = Class.forName("com.miui.privacy.WNProvider", false, loader)
        val checker = Class.forName("com.miui.privacy.WNChecker", false, loader)
        val result = Class.forName("com.miui.privacy.WNChecker\$CheckResult", false, loader)
        val cache = Class.forName("com.miui.privacy.WNChecker\$NameCacheData", false, loader)
        val application = Class.forName("com.hyperos.security.Application", false, loader)
            .getDeclaredMethod("getApplication")
        val getApplication = module.getInvoker(application)
        val makeResult = module.getInvoker(
            result.getDeclaredConstructor(Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType),
        )
        val cacheType = cache.getDeclaredField("type").apply { isAccessible = true }
        val call = provider.getDeclaredMethod(
            "call", String::class.java, String::class.java, Bundle::class.java,
        )
        val fromCache = checker.getDeclaredMethod("checkFromCache", Int::class.javaPrimitiveType, String::class.java)
        val immediately = checker.getDeclaredMethod("checkImmediately", Int::class.javaPrimitiveType, String::class.java)
        val fromRemote = checker.getDeclaredMethod("checkFromRemote", String::class.java, Int::class.javaPrimitiveType)
        val broadcast = checker.getDeclaredMethod("sendBroadcastIfNeeded", Boolean::class.javaPrimitiveType, cache)
        check(ContentProvider::class.java.isAssignableFrom(provider))
        check(listOf(fromCache, immediately, fromRemote).all {
            Modifier.isStatic(it.modifiers) && it.returnType == result
        })
        val sample = makeResult.newInstance(0, false)
        check(result.getDeclaredMethod("getState").invoke(sample) == 0)
        check(result.getDeclaredMethod("isHasQues").invoke(sample) == false)

        fun bypass(type: Int): Boolean {
            val context = getApplication.invoke(null) as? Context ?: return false
            val key = featureForType(type) ?: return false
            return enabled(context, key)
        }

        module.hook(call).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val method = chain.getArg(0) as? String
            val extras = chain.getArg(2) as? Bundle
            if ((method != "0" && method != "1") || extras == null || !extras.containsKey("key_type")) {
                return@intercept chain.proceed()
            }
            val type = extras.getInt("key_type", -1)
            val context = (chain.thisObject as? ContentProvider)?.context
            val key = featureForType(type)
            if (context == null || key == null || !enabled(context, key)) return@intercept chain.proceed()
            val response = Bundle().apply {
                putInt("key_state", 0)
                putBoolean("key_has_ques", false)
            }
            if (method == "1") {
                @Suppress("DEPRECATION")
                val callback = extras.getParcelable<Messenger>("callback") ?: return@intercept chain.proceed()
                callback.send(Message.obtain().apply { data = response })
            }
            module.log(Log.INFO, TAG, "Blocked name-check provider request, type=$type, method=$method.")
            response
        }
        for (method in listOf(fromCache, immediately, fromRemote)) {
            val typeIndex = if (method == fromRemote) 1 else 0
            module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val type = chain.getArg(typeIndex) as Int
                if (!bypass(type)) return@intercept chain.proceed()
                module.log(Log.INFO, TAG, "Blocked background name check, type=$type, entry=${method.name}.")
                makeResult.newInstance(0, false)
            }
        }
        // Scheduled checks can reject a name using pushed keywords without a network request.
        module.hook(broadcast).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val record = chain.getArg(1) ?: return@intercept chain.proceed()
            val type = cacheType.getInt(record)
            if (chain.getArg(0) != true || !bypass(type)) return@intercept chain.proceed()
            module.log(Log.INFO, TAG, "Suppressed name-reset notification, type=$type.")
            null
        }
        checker.declaredMethods.filter { !Modifier.isAbstract(it.modifiers) && !Modifier.isNative(it.modifiers) }
            .forEach { module.deoptimize(it) }
        provider.declaredMethods.filter { !Modifier.isAbstract(it.modifiers) && !Modifier.isNative(it.modifiers) }
            .forEach { module.deoptimize(it) }
        module.log(Log.INFO, TAG, "Background name-check and reset-notification hooks registered.")
    }

    private fun matchesDex(path: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        ZipFile(path).use { zip ->
            val dex = zip.getEntry("classes.dex") ?: return false
            zip.getInputStream(dex).use { input ->
                val buffer = ByteArray(32768)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == DEX_SHA256
    }

    companion object {
        const val PACKAGE = "com.lbe.security.miui"
        private const val TAG = "RemoveSystemRestrictions"
        private const val DEX_SHA256 = "4d49653e7a039803ecc69741772b626a0b767dc032929cee8eedba7597538d1c"

        fun featureForType(type: Int): String? = when (type) {
            0 -> SettingsProvider.KEY_BYPASS_HOTSPOT_NAME
            1 -> SettingsProvider.KEY_BYPASS_BLUETOOTH_NAME
            2, 3, 4 -> SettingsProvider.KEY_BYPASS_DEVICE_NAME
            else -> null
        }
    }
}
