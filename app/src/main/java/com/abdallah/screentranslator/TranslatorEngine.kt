package com.abdallah.screentranslator

import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class TranslatedBlock(val rect: Rect, val text: String)

class TranslatorEngine {
    var online = true
    private var released = false
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val latin by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val japanese by lazy { TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()) }
    private val korean by lazy { TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build()) }
    private val chinese by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }
    private val identifier by lazy { LanguageIdentification.getClient() }
    private val translators = HashMap<String, Translator>()

    fun translate(
        bitmap: Bitmap, lang: String,
        onError: (String) -> Unit,
        onResult: (List<TranslatedBlock>) -> Unit
    ) {
        val recognizers = when (lang) {
            "ja" -> listOf(japanese)
            "ko" -> listOf(korean)
            "zh" -> listOf(chinese)
            "auto" -> listOf(latin, japanese, korean)
            else -> listOf(latin)
        }
        recognize(InputImage.fromBitmap(bitmap, 0), recognizers, 0, onError) { items ->
            if (items.isEmpty() || released) onResult(emptyList())
            else if (online) translateOnline(items, lang, onError, onResult)
            else translateOffline(items, lang, onError, onResult)
        }
    }

    private fun recognize(
        image: InputImage, list: List<TextRecognizer>, index: Int,
        onError: (String) -> Unit, done: (List<TranslatedBlock>) -> Unit
    ) {
        list[index].process(image)
            .addOnSuccessListener { text ->
                val items = text.textBlocks.mapNotNull { b ->
                    val box = b.boundingBox
                    if (box == null || b.text.none { it.isLetter() }) null
                    else TranslatedBlock(box, b.text.replace("\n", " "))
                }
                if (items.isEmpty() && index < list.lastIndex) recognize(image, list, index + 1, onError, done)
                else done(items)
            }
            .addOnFailureListener { onError("معرفتش أقرا النص") }
    }

    private fun translateOnline(
        items: List<TranslatedBlock>, lang: String,
        onError: (String) -> Unit, onResult: (List<TranslatedBlock>) -> Unit
    ) {
        val source = if (lang == "zh") "zh-CN" else lang
        worker.execute {
            try {
                val out = items.map { TranslatedBlock(it.rect, google(it.text, source)) }
                main.post { onResult(out) }
            } catch (e: Exception) {
                main.post {
                    if (released) onResult(emptyList())
                    else translateOffline(items, lang, onError, onResult)
                }
            }
        }
    }

    private fun google(text: String, source: String): String {
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=" +
            source + "&tl=ar&dt=t&q=" + Uri.encode(text)
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 4000
        connection.readTimeout = 4000
        try {
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val parts = JSONArray(body).getJSONArray(0)
            return (0 until parts.length()).joinToString("") { parts.getJSONArray(it).getString(0) }
        } finally {
            connection.disconnect()
        }
    }

    private fun translateOffline(
        items: List<TranslatedBlock>, lang: String,
        onError: (String) -> Unit, onResult: (List<TranslatedBlock>) -> Unit
    ) {
        if (lang != "auto") {
            offline(items, lang, onError, onResult)
            return
        }
        identifier.identifyLanguage(items.joinToString(" ") { it.text })
            .addOnSuccessListener { offline(items, it, onError, onResult) }
            .addOnFailureListener { offline(items, "en", onError, onResult) }
    }

    private fun offline(
        items: List<TranslatedBlock>, code: String,
        onError: (String) -> Unit, onResult: (List<TranslatedBlock>) -> Unit
    ) {
        if (released) {
            onResult(emptyList())
            return
        }
        val source = TranslateLanguage.fromLanguageTag(code) ?: TranslateLanguage.ENGLISH
        if (source == TranslateLanguage.ARABIC) {
            onResult(emptyList())
            return
        }
        val translator = translators.getOrPut(source) {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(source)
                    .setTargetLanguage(TranslateLanguage.ARABIC)
                    .build()
            )
        }
        translator.downloadModelIfNeeded()
            .addOnSuccessListener {
                Tasks.whenAllSuccess<String>(items.map { translator.translate(it.text) })
                    .addOnSuccessListener { texts ->
                        onResult(items.mapIndexed { i, item -> TranslatedBlock(item.rect, texts[i]) })
                    }
                    .addOnFailureListener { onError("الترجمة فشلت") }
            }
            .addOnFailureListener { onError("محتاج نت لتحميل ملف اللغة أول مرة") }
    }

    fun release() {
        released = true
        worker.shutdown()
        translators.values.forEach { it.close() }
        latin.close()
        japanese.close()
        korean.close()
        chinese.close()
        identifier.close()
    }
}
