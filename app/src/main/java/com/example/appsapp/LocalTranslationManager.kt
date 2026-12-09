package com.example.appsapp

import android.content.Context
import android.content.res.Resources
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.View
import android.view.translation.TranslationCapability
import android.view.translation.TranslationContext
import android.view.translation.TranslationManager
import android.view.translation.TranslationRequest
import android.view.translation.TranslationRequestValue
import android.view.translation.TranslationResponse
import android.view.translation.TranslationSpec
import android.view.translation.Translator
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.LayoutInflaterCompat
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object LocalTranslationManager {

    private const val TAG = "LocalTranslation"
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val APP_NS = "http://schemas.android.com/apk/res-auto"
    private const val TRANSLATIONS_DIR = "translations"
    private const val BATCH_SIZE = 25
    private const val TRANSLATION_TIMEOUT_MS = 10_000L

    private val NON_TRANSLATABLE_KEYS = setOf(
        "app_name",
        "tile_accessibility_label",
        "privacy_policy_source_url"
    )

    private val PLACEHOLDER_REGEX = Regex("%(\\d+\\$)?[\\-+# 0,(]*\\d*(\\.\\d+)?[a-zA-Z%]")

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    // resId -> translated string
    private val translationsById = ConcurrentHashMap<Int, String>()
    // entryName -> CachedEntry(src, dst)
    private val cacheByName = ConcurrentHashMap<String, CachedEntry>()

    @Volatile
    private var loadedLanguage: String? = null

    @Volatile
    private var sessionCheckedLanguage: String? = null

    private data class CachedEntry(val src: String, val dst: String)
    private data class StringEntry(val resId: Int, val name: String, val sourceText: String)

    fun getTargetLanguage(): String {
        return Locale.getDefault().language.lowercase(Locale.ROOT)
    }

    fun hasTranslations(): Boolean {
        val lang = getTargetLanguage()
        return lang.isNotEmpty() && lang != "en" && loadedLanguage == lang && translationsById.isNotEmpty()
    }

    fun getTranslated(resId: Int): String? {
        if (!hasTranslations()) return null
        return translationsById[resId]
    }

    /**
     * Loads any previously saved translation schema from local storage into memory.
     * Fast (< 2 ms) and safe on all Android versions.
     */
    fun initFromCache(context: Context) {
        val targetLang = getTargetLanguage()
        if (targetLang.isEmpty() || targetLang == "en") {
            clearMemory()
            return
        }
        if (loadedLanguage == targetLang && translationsById.isNotEmpty()) {
            return
        }
        loadCacheForLanguage(context.applicationContext, targetLang)
    }

    /**
     * Returns true only if the device is Android 12+, system language is not English,
     * we haven't already checked this language in the current session, and there are
     * untranslated or changed strings missing from the local cache.
     */
    fun shouldPrepareTranslations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val targetLang = getTargetLanguage()
        if (targetLang.isEmpty() || targetLang == "en") return false

        initFromCache(context)
        if (sessionCheckedLanguage == targetLang) return false

        val missing = collectMissingStrings(context.applicationContext)
        if (missing.isEmpty()) {
            sessionCheckedLanguage = targetLang
            return false
        }
        return true
    }

    /**
     * Checks if on-device translation for en -> system language is already available
     * on the device (STATE_ON_DEVICE, without downloading any models). If available,
     * translates missing strings, saves the schema to local JSON, and invokes [onFinished]
     * on the main thread. Otherwise immediately invokes [onFinished] with false.
     */
    fun prepareTranslationsIfSupported(context: Context, onFinished: (Boolean) -> Unit) {
        val appContext = context.applicationContext
        val targetLang = getTargetLanguage()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || targetLang.isEmpty() || targetLang == "en") {
            mainHandler.post { onFinished(false) }
            return
        }

        val completed = AtomicBoolean(false)
        val finishOnce: (Boolean) -> Unit = { translated ->
            if (completed.compareAndSet(false, true)) {
                sessionCheckedLanguage = targetLang
                mainHandler.post { onFinished(translated) }
            }
        }

        // Safety timeout so the loading screen can never hang
        mainHandler.postDelayed({ finishOnce(false) }, TRANSLATION_TIMEOUT_MS)

        executor.execute {
            try {
                loadCacheForLanguage(appContext, targetLang)
                val missing = collectMissingStrings(appContext)
                if (missing.isEmpty()) {
                    finishOnce(false)
                    return@execute
                }

                val translated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Api31Translator.translate(appContext, targetLang, missing)
                } else {
                    false
                }
                if (translated) {
                    saveCacheForLanguage(appContext, targetLang)
                    loadedLanguage = targetLang
                }
                finishOnce(translated)
            } catch (e: Exception) {
                Log.w(TAG, "On-device translation skipped due to error", e)
                finishOnce(false)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private object Api31Translator {
        fun translate(
            context: Context,
            targetLang: String,
            missing: List<StringEntry>
        ): Boolean {
        val translationManager = context.getSystemService(TranslationManager::class.java)
            ?: return false

        val capabilities = translationManager.getOnDeviceTranslationCapabilities(
            TranslationSpec.DATA_FORMAT_TEXT,
            TranslationSpec.DATA_FORMAT_TEXT
        )

        val matchedCapability = capabilities.firstOrNull { capability ->
            capability.state == TranslationCapability.STATE_ON_DEVICE &&
                capability.sourceSpec.locale.language.equals("en", ignoreCase = true) &&
                capability.targetSpec.locale.language.equals(targetLang, ignoreCase = true)
        } ?: return false

        val sourceSpec = TranslationSpec(
            matchedCapability.sourceSpec.locale,
            TranslationSpec.DATA_FORMAT_TEXT
        )
        val targetSpec = TranslationSpec(
            matchedCapability.targetSpec.locale,
            TranslationSpec.DATA_FORMAT_TEXT
        )

        val translationContext = TranslationContext.Builder(sourceSpec, targetSpec).build()

        val directExecutor = Executor { it.run() }

        var translator: Translator? = null
        val createLatch = CountDownLatch(1)
        translationManager.createOnDeviceTranslator(
            translationContext,
            directExecutor
        ) { created ->
            translator = created
            createLatch.countDown()
        }

        if (!createLatch.await(3, TimeUnit.SECONDS)) {
            return false
        }

        val activeTranslator = translator ?: return false
        var translatedCount = 0

        try {
            val chunks = missing.chunked(BATCH_SIZE)
            for (chunk in chunks) {
                val protectedItems = chunk.map { protectPlaceholders(it.sourceText) }
                val requestValues = protectedItems.map { (masked, _) ->
                    TranslationRequestValue.forText(masked)
                }
                val request = TranslationRequest.Builder()
                    .setTranslationRequestValues(requestValues)
                    .build()

                var batchResponse: TranslationResponse? = null
                val batchLatch = CountDownLatch(1)
                activeTranslator.translate(request, null, directExecutor) { response ->
                    batchResponse = response
                    batchLatch.countDown()
                }

                if (!batchLatch.await(5, TimeUnit.SECONDS)) {
                    break
                }

                val response = batchResponse ?: continue
                if (response.translationStatus != TranslationResponse.TRANSLATION_STATUS_SUCCESS) {
                    continue
                }

                val values = response.translationResponseValues
                for (i in chunk.indices) {
                    val translatedRaw = values.get(i)?.text?.toString() ?: continue
                    val entry = chunk[i]
                    val restored = restorePlaceholders(translatedRaw, protectedItems[i].second)
                    if (restored.isNotBlank()) {
                        cacheByName[entry.name] = CachedEntry(entry.sourceText, restored)
                        translationsById[entry.resId] = restored
                        translatedCount++
                    }
                }
            }
        } finally {
            try {
                activeTranslator.destroy()
            } catch (_: Exception) {
            }
        }

        return translatedCount > 0
        }
    }

    private fun protectPlaceholders(text: String): Pair<String, List<String>> {
        val placeholders = mutableListOf<String>()
        val masked = PLACEHOLDER_REGEX.replace(text) { match ->
            val index = placeholders.size
            placeholders.add(match.value)
            "__PH${index}__"
        }
        return masked to placeholders
    }

    private fun restorePlaceholders(text: String, placeholders: List<String>): String {
        var result = text
        placeholders.forEachIndexed { index, original ->
            val tokenRegex = Regex("__\\s*PH\\s*$index\\s*__", RegexOption.IGNORE_CASE)
            result = tokenRegex.replace(result, Regex.escapeReplacement(original))
        }
        return result
    }

    private fun collectAllStrings(context: Context): List<StringEntry> {
        val baseResources = context.resources
        val entries = mutableListOf<StringEntry>()
        for (field in R.string::class.java.fields) {
            val name = field.name
            if (name in NON_TRANSLATABLE_KEYS) continue
            try {
                val resId = field.getInt(null)
                val sourceText = baseResources.getString(resId)
                if (sourceText.isNotBlank()) {
                    entries.add(StringEntry(resId, name, sourceText))
                }
            } catch (_: Exception) {
            }
        }
        return entries
    }

    private fun collectMissingStrings(context: Context): List<StringEntry> {
        return collectAllStrings(context).filter { entry ->
            val cached = cacheByName[entry.name]
            cached == null || cached.src != entry.sourceText || cached.dst.isBlank()
        }
    }

    private fun cacheFile(context: Context, lang: String): File {
        val dir = File(context.filesDir, TRANSLATIONS_DIR)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "$lang.json")
    }

    private fun loadCacheForLanguage(context: Context, lang: String) {
        clearMemory()
        val file = cacheFile(context, lang)
        if (!file.exists()) return

        try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val stringsObj = root.optJSONObject("strings") ?: return
            val allStrings = collectAllStrings(context).associateBy { it.name }

            val keys = stringsObj.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val item = stringsObj.optJSONObject(name) ?: continue
                val src = item.optString("src", "")
                val dst = item.optString("dst", "")
                if (src.isNotEmpty() && dst.isNotEmpty()) {
                    cacheByName[name] = CachedEntry(src, dst)
                    val current = allStrings[name]
                    if (current != null && current.sourceText == src) {
                        translationsById[current.resId] = dst
                    }
                }
            }
            if (translationsById.isNotEmpty()) {
                loadedLanguage = lang
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read translation cache for $lang", e)
            clearMemory()
        }
    }

    private fun saveCacheForLanguage(context: Context, lang: String) {
        try {
            val root = JSONObject()
            root.put("lang", lang)
            val stringsObj = JSONObject()
            for ((name, entry) in cacheByName) {
                val item = JSONObject()
                item.put("src", entry.src)
                item.put("dst", entry.dst)
                stringsObj.put(name, item)
            }
            root.put("strings", stringsObj)

            val target = cacheFile(context, lang)
            val tmp = File(target.parentFile, "$lang.json.tmp")
            tmp.writeText(root.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save translation cache for $lang", e)
        }
    }

    private fun clearMemory() {
        translationsById.clear()
        cacheByName.clear()
        loadedLanguage = null
    }

    fun wrapResources(base: Resources): Resources {
        return TranslatedResources(base)
    }

    /**
     * Installs a LayoutInflater.Factory2 before super.onCreate() so XML @string/...
     * attributes on TextViews, Buttons, Toolbars, etc. automatically receive cached translations.
     */
    fun installViewTranslationFactory(activity: AppCompatActivity) {
        val inflater = activity.layoutInflater
        if (inflater.factory2 != null) return

        LayoutInflaterCompat.setFactory2(inflater, object : LayoutInflater.Factory2 {
            override fun onCreateView(
                parent: View?,
                name: String,
                context: Context,
                attrs: AttributeSet
            ): View? {
                var view = activity.delegate.createView(parent, name, context, attrs)
                if (view == null && name.contains('.') && hasTranslations() && hasTranslatableAttribute(attrs)) {
                    view = try {
                        inflater.createView(name, null, attrs)
                    } catch (_: Exception) {
                        null
                    }
                }
                if (view != null && hasTranslations()) {
                    applyTranslatedAttributes(view, attrs)
                }
                return view
            }

            override fun onCreateView(name: String, context: Context, attrs: AttributeSet): View? {
                return onCreateView(null, name, context, attrs)
            }
        })
    }

    private fun hasTranslatableAttribute(attrs: AttributeSet): Boolean {
        return attrs.getAttributeResourceValue(ANDROID_NS, "text", 0) != 0 ||
            attrs.getAttributeResourceValue(ANDROID_NS, "hint", 0) != 0 ||
            attrs.getAttributeResourceValue(ANDROID_NS, "contentDescription", 0) != 0 ||
            attrs.getAttributeResourceValue(APP_NS, "title", 0) != 0 ||
            attrs.getAttributeResourceValue(ANDROID_NS, "title", 0) != 0
    }

    private fun applyTranslatedAttributes(view: View, attrs: AttributeSet) {
        if (view is TextView) {
            val textResId = attrs.getAttributeResourceValue(ANDROID_NS, "text", 0)
            if (textResId != 0) {
                getTranslated(textResId)?.let { view.text = it }
            }
            val hintResId = attrs.getAttributeResourceValue(ANDROID_NS, "hint", 0)
            if (hintResId != 0) {
                getTranslated(hintResId)?.let { view.hint = it }
            }
        }
        if (view is Toolbar) {
            val titleResId = attrs.getAttributeResourceValue(APP_NS, "title", 0)
                .takeIf { it != 0 }
                ?: attrs.getAttributeResourceValue(ANDROID_NS, "title", 0)
            if (titleResId != 0) {
                getTranslated(titleResId)?.let { view.title = it }
            }
        }
        val descResId = attrs.getAttributeResourceValue(ANDROID_NS, "contentDescription", 0)
        if (descResId != 0) {
            getTranslated(descResId)?.let { view.contentDescription = it }
        }
    }

    /**
     * Updates menu item titles from translated string resources.
     */
    fun translateMenu(context: Context, menu: Menu, itemToStringRes: Map<Int, Int>) {
        if (!hasTranslations()) return
        for ((itemId, stringRes) in itemToStringRes) {
            menu.findItem(itemId)?.title = context.getString(stringRes)
        }
    }

    @Suppress("DEPRECATION")
    private class TranslatedResources(private val base: Resources) :
        Resources(base.assets, base.displayMetrics, base.configuration) {

        override fun getText(id: Int): CharSequence {
            return getTranslated(id) ?: base.getText(id)
        }

        override fun getText(id: Int, def: CharSequence?): CharSequence? {
            return getTranslated(id) ?: base.getText(id, def)
        }

        override fun getString(id: Int): String {
            return getTranslated(id) ?: base.getString(id)
        }

        override fun getString(id: Int, vararg formatArgs: Any): String {
            val translated = getTranslated(id) ?: return base.getString(id, *formatArgs)
            return try {
                String.format(Locale.getDefault(), translated, *formatArgs)
            } catch (_: Exception) {
                base.getString(id, *formatArgs)
            }
        }
    }
}
