package com.example.service.audio

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.ln

/**
 * Searchable AutoEQ headphone compensation repository & curve parser.
 * Combines offline popular reference headphone profiles with live AutoEQ GitHub index lookup.
 */
class AutoEqRepository(private val context: Context? = null) {

    companion object {
        private const val TAG = "AutoEqRepository"
        private const val AUTOEQ_INDEX_URL = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/INDEX.md"
        private const val AUTOEQ_RAW_BASE = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"
        private const val CACHE_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000L

        /**
         * Curated offline headphone targets so AutoEQ works out-of-the-box without network.
         */
        val BUILTIN_PROFILES: List<AutoEqProfile> = listOf(
            AutoEqProfile(
                id = "builtin_airpods_pro_2",
                name = "Apple AirPods Pro 2",
                source = "oratory1990 Harman",
                preampDb = -4.2f,
                bandsDb = listOf(-1.5f, -0.5f, 0.5f, 1.0f, 0.5f, -1.0f, 1.5f, 3.5f, 2.0f, 0.5f)
            ),
            AutoEqProfile(
                id = "builtin_wh1000xm5",
                name = "Sony WH-1000XM5",
                source = "oratory1990",
                preampDb = -6.0f,
                bandsDb = listOf(-4.5f, -4.0f, -3.0f, -1.5f, 1.5f, 3.0f, 2.5f, 4.5f, 5.5f, 2.5f)
            ),
            AutoEqProfile(
                id = "builtin_wh1000xm4",
                name = "Sony WH-1000XM4",
                source = "oratory1990",
                preampDb = -6.5f,
                bandsDb = listOf(-5.0f, -5.5f, -4.0f, -2.0f, 1.0f, 3.0f, 3.5f, 5.0f, 6.0f, 3.0f)
            ),
            AutoEqProfile(
                id = "builtin_buds2_pro",
                name = "Samsung Galaxy Buds2 Pro",
                source = "crinacle Harman",
                preampDb = -4.0f,
                bandsDb = listOf(-1.5f, -1.0f, 0.5f, 1.5f, 0.5f, -0.5f, -1.5f, 2.5f, -2.5f, 1.0f)
            ),
            AutoEqProfile(
                id = "builtin_hd600",
                name = "Sennheiser HD 600",
                source = "oratory1990",
                preampDb = -5.5f,
                bandsDb = listOf(5.5f, 4.5f, 1.5f, -1.5f, -1.0f, 0f, -1.5f, -0.5f, 2.5f, 3.5f)
            ),
            AutoEqProfile(
                id = "builtin_hd650",
                name = "Sennheiser HD 650",
                source = "oratory1990",
                preampDb = -6.0f,
                bandsDb = listOf(5.5f, 4.5f, 0.5f, -2.5f, -1.0f, 0.5f, 1.5f, 2.5f, 4.0f, 4.0f)
            ),
            AutoEqProfile(
                id = "builtin_dt770",
                name = "Beyerdynamic DT 770 Pro 80 Ohm",
                source = "oratory1990",
                preampDb = -5.5f,
                bandsDb = listOf(4.0f, 3.0f, 1.0f, 3.5f, 1.0f, -0.5f, 1.5f, -3.5f, -4.0f, 2.0f)
            ),
            AutoEqProfile(
                id = "builtin_ath_m50x",
                name = "Audio-Technica ATH-M50x",
                source = "oratory1990",
                preampDb = -5.0f,
                bandsDb = listOf(1.5f, -2.0f, -3.0f, 1.5f, 2.5f, 1.0f, -0.5f, 1.5f, -3.0f, 3.0f)
            ),
            AutoEqProfile(
                id = "builtin_moondrop_chu2",
                name = "Moondrop Chu II",
                source = "crinacle",
                preampDb = -3.0f,
                bandsDb = listOf(0.5f, 0.0f, -0.5f, 0.5f, 1.0f, 0.0f, -1.0f, 1.5f, 2.0f, -1.5f)
            )
        )

        /**
         * Parses FixedBandEQ / GraphicEQ text formats into a 10-band ISO curve.
         */
        fun parseFixedOrGraphicEq(rawText: String, name: String, source: String): AutoEqProfile? {
            if (rawText.isBlank()) return null
            var preamp = 0f
            val freqToGain = mutableListOf<Pair<Float, Float>>()

            val preampRegex = Regex("""Preamp:\s*([+-]?\d+(?:\.\d+)?)\s*dB""", RegexOption.IGNORE_CASE)
            val filterRegex = Regex("""Filter\s+\d+:\s*ON\s+\w+\s+Fc\s+(\d+(?:\.\d+)?)\s*Hz\s+Gain\s+([+-]?\d+(?:\.\d+)?)\s*dB""", RegexOption.IGNORE_CASE)
            val graphicRegex = Regex("""GraphicEQ:\s*(.+)""", RegexOption.IGNORE_CASE)

            for (line in rawText.lines()) {
                val trimmed = line.trim()
                preampRegex.find(trimmed)?.let { m ->
                    preamp = (m.groupValues[1].toFloatOrNull() ?: 0f).coerceIn(-30f, 0f)
                }
                filterRegex.find(trimmed)?.let { m ->
                    val hz = m.groupValues[1].toFloatOrNull() ?: return@let
                    val db = m.groupValues[2].toFloatOrNull() ?: return@let
                    freqToGain.add(hz to db.coerceIn(-12f, 12f))
                }
                graphicRegex.find(trimmed)?.let { m ->
                    val pairs = m.groupValues[1].split(";")
                    for (pair in pairs) {
                        val parts = pair.trim().split(Regex("""\s+"""))
                        if (parts.size >= 2) {
                            val hz = parts[0].toFloatOrNull() ?: continue
                            val db = parts[1].toFloatOrNull() ?: continue
                            freqToGain.add(hz to db.coerceIn(-12f, 12f))
                        }
                    }
                }
            }

            if (freqToGain.isEmpty()) return null
            val sorted = freqToGain.sortedBy { it.first }
            val mappedBands = EQUALIZER_BAND_FREQUENCIES_HZ.map { targetHz ->
                interpolateGainDb(targetHz, sorted).coerceIn(-12f, 12f)
            }
            val computedPreamp = if (preamp < 0f) preamp else -(mappedBands.maxOrNull()?.coerceAtLeast(0f) ?: 0f)
            return AutoEqProfile(
                id = "autoeq_${name.hashCode()}_${source.hashCode()}",
                name = name,
                source = source,
                preampDb = computedPreamp.coerceIn(-30f, 0f),
                bandsDb = mappedBands
            )
        }

        fun interpolateGainDb(targetHz: Float, points: List<Pair<Float, Float>>): Float {
            if (points.isEmpty()) return 0f
            if (targetHz <= points.first().first) return points.first().second
            if (targetHz >= points.last().first) return points.last().second
            for (i in 0 until points.lastIndex) {
                val (f1, g1) = points[i]
                val (f2, g2) = points[i + 1]
                if (abs(targetHz - f1) < 0.5f) return g1
                if (targetHz in f1..f2 && f2 > f1) {
                    val logT = (ln(targetHz) - ln(f1)) / (ln(f2) - ln(f1))
                    return g1 + (g2 - g1) * logT
                }
            }
            return 0f
        }
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var indexedRemoteProfiles: List<AutoEqProfile> = emptyList()

    suspend fun search(query: String): List<AutoEqProfile> = withContext(Dispatchers.IO) {
        val all = (BUILTIN_PROFILES + indexedRemoteProfiles).distinctBy { "${it.name.lowercase()}_${it.source.lowercase()}" }
        val clean = query.trim().lowercase()
        if (clean.isBlank()) return@withContext all.take(40)
        all.filter {
            it.name.lowercase().contains(clean) || it.source.lowercase().contains(clean)
        }.take(60)
    }

    suspend fun refreshIndex(force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val cacheFile = context?.let { File(it.cacheDir, "autoeq_index.md") }
        try {
            val mdText = if (!force && cacheFile != null && cacheFile.exists() &&
                (System.currentTimeMillis() - cacheFile.lastModified()) < CACHE_MAX_AGE_MS
            ) {
                cacheFile.readText(Charsets.UTF_8)
            } else {
                val req = Request.Builder().url(AUTOEQ_INDEX_URL).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext false
                    val body = resp.body?.string() ?: return@withContext false
                    runCatching { cacheFile?.writeText(body, Charsets.UTF_8) }
                    body
                }
            }
            val parsed = parseIndexMarkdown(mdText)
            if (parsed.isNotEmpty()) {
                indexedRemoteProfiles = parsed
                return@withContext true
            }
            false
        } catch (e: Exception) {
            Log.d(TAG, "AutoEQ index refresh skipped: ${e.message}")
            false
        }
    }

    suspend fun loadCurve(profile: AutoEqProfile): AutoEqProfile? = withContext(Dispatchers.IO) {
        if (profile.bandsDb.size == 10) return@withContext profile
        if (profile.path.isBlank()) return@withContext null
        try {
            val encodedPath = profile.path.trimStart('/').replace(" ", "%20")
            val modelName = profile.path.substringAfterLast("/")
            val eqFileName = "${modelName.replace(" ", "%20")}%20FixedBandEQ.txt"
            val url = "$AUTOEQ_RAW_BASE$encodedPath/$eqFileName"
            val req = Request.Builder().url(url).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body?.string() ?: return@withContext null
                parseFixedOrGraphicEq(body, profile.name, profile.source)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load AutoEQ curve for ${profile.name}: ${e.message}")
            null
        }
    }

    private fun parseIndexMarkdown(markdown: String): List<AutoEqProfile> {
        // Matches AutoEQ INDEX.md lines like: - [Model Name](./source/type/Model%20Name) by source
        val linkRegex = Regex("""-\s*\[([^\]]+)\]\(\./([^)]+)\)""")
        val list = mutableListOf<AutoEqProfile>()
        for (line in markdown.lines()) {
            val match = linkRegex.find(line) ?: continue
            val name = match.groupValues[1].trim()
            val relPath = match.groupValues[2].trim().replace("%20", " ")
            val source = relPath.substringBefore("/", "AutoEQ")
            list.add(
                AutoEqProfile(
                    id = "idx_${relPath.hashCode()}",
                    name = name,
                    source = source,
                    path = relPath
                )
            )
            if (list.size >= 800) break
        }
        return list
    }
}
