package com.justdataplease.justviewer.music

import android.content.Context
import android.util.LruCache
import com.google.mlkit.common.MlKit
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.justdataplease.justviewer.data.Prefs
import com.justdataplease.justviewer.online
import com.justdataplease.justviewer.unmetered
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** What lyrics can be translated to. */
enum class LyricsIn(val code: String, val label: String) {
    English("en", "English"), Greek("el", "Ελληνικά");

    companion object {
        fun of(code: String?) = entries.find { it.code == code }
    }
}

/** How far the translation of a song's lyrics is. */
sealed interface Translated {
    data object Working : Translated
    /** Google's files for these [languages] have to be downloaded first. */
    data class Needs(val languages: List<String>) : Translated
    data class Downloading(val waitingFor: String?) : Translated
    /** By line of the original, and more with every line; one that isn't in it stays as it is. */
    data class Ready(val lines: Map<String, String>) : Translated
    data object Unsupported : Translated
    data object Failed : Translated
}

/** Google's ML Kit translates on the phone itself, so the lyrics go nowhere. It only starts once a translation is wanted. */
class LyricsTranslator(private val context: Context, private val prefs: Prefs) {
    /** The last songs' lines. Only in memory: Google's terms are against storing them, and the phone makes them again in a moment. */
    private val done = LruCache<String, Map<String, String>>(50)
    private val models by lazy {
        MlKit.initialize(context)
        RemoteModelManager.getInstance()
    }
    /** Languages the person wants the files of, and whether that goes for mobile data too. */
    private val allowed = ConcurrentHashMap<String, Boolean>()

    /** Not asked again when the next song needs them too, except when they would now come over mobile data. */
    fun allow(languages: List<String>) {
        for (code in languages) allowed[code] = !context.unmetered
    }

    /** Translates in the order of [lines]. */
    fun translate(file: MusicFile, lines: List<LyricLine>, to: LyricsIn): Flow<Translated> = flow {
        val key = "${file.key}:${to.code}"
        done[key]?.let {
            emit(Translated.Ready(it))
            return@flow
        }
        emit(Translated.Working)
        val models = models
        // A song can be in two languages, such as Greek with an English chorus.
        val (greek, other) = split(lines)
        val work = LinkedHashMap<String, List<String>>()
        if (greek.isNotEmpty() && to != LyricsIn.Greek) work["el"] = greek
        if (other.isNotEmpty() && (greek.isEmpty() || sayEnough(other))) {
            val from = language(other)
            if (from != null && from != to.code) work[from] = work[from].orEmpty() + other
            if (from == null && greek.isEmpty()) {
                emit(Translated.Unsupported)
                return@flow
            }
        }
        val result = HashMap<String, String>()
        suspend fun translate(from: String) {
            val options = TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to.code).build()
            Translation.getClient(options).use { client ->
                for (text in work.getValue(from)) {
                    val translated = client.translate(finalSigma(text)).await().trim()
                    if (translated.isEmpty() || translated.equals(text, ignoreCase = true)) continue
                    result[text] = translated
                    emit(Translated.Ready(result.toMap()))
                }
            }
        }
        // English is part of the app. Between two other languages Google goes through English.
        val missing = if (work.isEmpty()) emptyList() else (work.keys + to.code - "en").filter { !models.isModelDownloaded(model(it)).await() }
        val (later, now) = work.keys.partition { it in missing || to.code in missing }
        for (from in now) translate(from)
        if (later.isNotEmpty()) {
            if (missing.any { allowed[it] == null || allowed[it] == false && !context.unmetered }) {
                emit(Translated.Needs(missing))
                return@flow
            }
            prefs.translationFiles = true
            val wifi = missing.any { allowed[it] == false }
            val conditions = DownloadConditions.Builder().apply { if (wifi) requireWifi() }.build()
            val downloads = missing.map { models.download(model(it), conditions) }
            // Without a connection Android just waits for one, so that is what the player says.
            while (downloads.any { !it.isComplete }) {
                emit(Translated.Downloading(if (!context.online) "a connection" else if (wifi && !context.unmetered) "Wi-Fi" else null))
                delay(500)
            }
            downloads.forEach { it.await() }
            for (from in later) translate(from)
        }
        done.put(key, result)
        emit(Translated.Ready(result))
    }.catch { emit(Translated.Failed) }.flowOn(Dispatchers.IO)

    /** Null when it can't be told, or when Google doesn't translate it, such as Greek in Latin letters. */
    private suspend fun language(lines: List<String>): String? {
        val tag = LanguageIdentification.getClient().use { it.identifyLanguage(lines.joinToString("\n").take(3_000)).await() }
        // Filipino has one name when it is recognised and another when it is translated.
        return if (tag.endsWith("-Latn")) null else TranslateLanguage.fromLanguageTag(if (tag == "fil") "tl" else tag)
    }

    private fun model(code: String) = TranslateRemoteModel.Builder(code).build()

    /** The languages whose files are on the phone. */
    suspend fun downloaded(): List<String> = withContext(Dispatchers.IO) {
        if (!prefs.translationFiles) emptyList()
        else models.getDownloadedModels(TranslateRemoteModel::class.java).await().map { it.language } - "en"
    }

    suspend fun removeDownloaded() {
        // Also stops a download that is still running.
        for (code in downloaded().toSet() + allowed.keys) models.deleteDownloadedModel(model(code)).await()
        allowed.clear()
    }

    companion object {
        /** The different lines with words in them: those in Greek letters, and the others. */
        fun split(lines: List<LyricLine>): Pair<List<String>, List<String>> =
            lines.flatMap { it.text.lines() }.map { it.trim() }.filter { it.any(Char::isLetter) }.distinct().partition { text ->
                text.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.GREEK } * 2 > text.count(Char::isLetter)
            }

        private val word = Regex("""\p{L}+""")

        /** A few words like "oh yeah" or "la la la" in a Greek song say nothing about their language. */
        fun sayEnough(lines: List<String>) =
            lines.flatMap { line -> word.findAll(line.lowercase()).map { it.value } }.distinct().sumOf { it.length } >= 15

        private val sigmaAtTheEnd = Regex("""(?<=\p{L})σ(?!\p{L})""")

        /** Many Greek lyrics have σ at the end of a word. Google only knows the word with ς. */
        fun finalSigma(text: String) = text.replace(sigmaAtTheEnd, "ς")

        /** What goes under [text], or null when nothing in it was translated. */
        fun under(text: String, lines: Map<String, String>): String? {
            val parts = text.lines().map { it.trim() }
            return if (parts.none(lines::containsKey)) null else parts.joinToString("\n") { lines[it] ?: it }
        }
    }
}
