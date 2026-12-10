/*
 * Copyright (C) 2024–2026 Nguyễn Đức Tuấn Minh (maxrave-dev) <ndtminh2608@gmail.com>
 * Thermal Receiptify-style PNG generator concept adapted from SimpMusic v2.7.0 (ListeningReceipt.kt).
 *
 * Licensed under the GNU General Public License Version 3.0 (GPL-3.0-only).
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *     https://www.gnu.org/licenses/gpl-3.0.html
 */

package com.example.ui.screens.analytics

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.service.analytics.AnalyticsReport
import com.example.service.analytics.MonthlyRecapReport
import com.example.service.analytics.WrappedReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

object ReceiptBitmapExporter {

    fun renderReceiptBitmap(report: AnalyticsReport, userName: String): Bitmap {
        val songs = report.topSongs.take(10)
        val width = 880
        val rowHeight = 58
        val height = 560 + songs.size * rowHeight
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Monochrome thermal paper background
        canvas.drawColor(Color.parseColor("#F4F4F0"))

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111111")
            textSize = 46f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#222222")
            textSize = 24f
            typeface = Typeface.MONOSPACE
        }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#555555")
            textSize = 21f
            typeface = Typeface.MONOSPACE
        }
        val rightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111111")
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#888888")
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
        }

        var y = 84f
        canvas.drawText("ANYFY RECEIPT", width / 2f, y, titlePaint)
        y += 42f
        val dateStr = SimpleDateFormat("MMM dd, yyyy", Locale.US).format(Date())
        mutedPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("${report.range.label.uppercase(Locale.US)}  •  $dateStr", width / 2f, y, mutedPaint)
        y += 34f
        canvas.drawText("LISTENER: ${userName.ifBlank { "ANYFY USER" }.uppercase(Locale.US)}", width / 2f, y, mutedPaint)

        y += 32f
        canvas.drawLine(48f, y, width - 48f, y, dashPaint)
        y += 40f

        mutedPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("QTY  TRACK", 52f, y, mutedPaint)
        mutedPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("MINS", width - 52f, y, mutedPaint)
        y += 26f
        canvas.drawLine(48f, y, width - 48f, y, dashPaint)
        y += 44f

        songs.forEachIndexed { idx, item ->
            val rank = String.format(Locale.US, "%02d", idx + 1)
            val titleClip = if (item.title.length > 28) item.title.take(27) + "…" else item.title
            val artistClip = if (item.subtitle.length > 34) item.subtitle.take(33) + "…" else item.subtitle
            canvas.drawText("$rank   $titleClip", 52f, y, monoPaint)
            canvas.drawText("${item.minutes}m", width - 52f, y, rightPaint)
            y += 24f
            mutedPaint.textAlign = Paint.Align.LEFT
            canvas.drawText("     $artistClip  (${item.plays}x)", 52f, y, mutedPaint)
            y += rowHeight - 24f
        }

        y += 10f
        canvas.drawLine(48f, y, width - 48f, y, dashPaint)
        y += 46f

        canvas.drawText("ITEM COUNT: ${report.totalPlays} PLAYS", 52f, y, monoPaint)
        canvas.drawText("${report.totalMinutes} MIN", width - 52f, y, rightPaint)
        y += 34f
        canvas.drawText("UNIQUE ARTISTS: ${report.uniqueArtists}", 52f, y, monoPaint)
        canvas.drawText("${report.longestStreakDays}D STREAK", width - 52f, y, rightPaint)

        y += 42f
        canvas.drawLine(48f, y, width - 48f, y, dashPaint)
        y += 44f

        // Monochrome barcode stripes
        val barPaint = Paint().apply { color = Color.parseColor("#111111") }
        var bx = 120f
        var i = 0
        while (bx < width - 120f) {
            val w = if ((i * 7 + report.totalPlays) % 3 == 0) 6f else 3f
            canvas.drawRect(bx, y, bx + w, y + 54f, barPaint)
            bx += w + if (i % 2 == 0) 5f else 9f
            i++
        }
        y += 88f
        mutedPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("THANK YOU FOR LISTENING ON ANYFY", width / 2f, y, mutedPaint)

        return bitmap
    }

    fun renderWrappedCardBitmap(
        report: WrappedReport,
        userName: String,
        slideIndex: Int? = null
    ): Bitmap {
        val inferredKind = when (slideIndex) {
            0 -> "INTRO"
            1 -> "TOTAL_TIME"
            2 -> "TOP_ARTISTS"
            3 -> "TOP_5_SONGS"
            else -> null
        }
        return drawWrappedCardToBitmap(
            report = report,
            userName = userName,
            slideKind = inferredKind,
            heroBitmap = null,
            isCircularHero = false
        )
    }

    suspend fun renderWrappedCardWithArtworkBitmap(
        context: Context,
        report: WrappedReport,
        userName: String,
        slideKind: String? = null,
        slideIndex: Int? = null
    ): Bitmap = withContext(Dispatchers.IO) {
        val kind = slideKind ?: when (slideIndex) {
            0 -> "INTRO"
            1 -> "TOTAL_TIME"
            2 -> "TOP_ARTISTS"
            3 -> "TOP_5_SONGS"
            else -> "SUMMARY"
        }
        val isCircular = kind == "TOP_ARTIST" || kind == "TOP_ARTISTS"
        val artUrl = when (kind) {
            "TOP_SONG", "TOP_5_SONGS" -> report.topSongs.firstOrNull { it.artwork.isNotBlank() }?.artwork.orEmpty()
            "TOP_ARTIST", "TOP_ARTISTS" -> report.topArtist?.artwork?.takeIf { it.isNotBlank() }
                ?: report.topArtists.firstOrNull { it.artwork.isNotBlank() }?.artwork.orEmpty()
            "TOP_ALBUM" -> report.topAlbum?.artwork?.takeIf { it.isNotBlank() }
                ?: report.topAlbums.firstOrNull { it.artwork.isNotBlank() }?.artwork.orEmpty()
            else -> report.topSongs.firstOrNull { it.artwork.isNotBlank() }?.artwork
                ?: report.topArtist?.artwork?.takeIf { it.isNotBlank() }
                ?: report.topAlbum?.artwork.orEmpty()
        }
        val heroBitmap = if (artUrl.isNotBlank()) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(artUrl)
                    .size(512)
                    .allowHardware(false)
                    .build()
                val res = Coil.imageLoader(context).execute(request)
                ((res as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            }.getOrNull()
        } else null

        drawWrappedCardToBitmap(
            report = report,
            userName = userName,
            slideKind = kind,
            heroBitmap = heroBitmap,
            isCircularHero = isCircular
        )
    }

    private fun drawWrappedCardToBitmap(
        report: WrappedReport,
        userName: String,
        slideKind: String?,
        heroBitmap: Bitmap?,
        isCircularHero: Boolean
    ): Bitmap {
        val width = 1080
        val height = 1350
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        canvas.drawColor(Color.parseColor("#0D0D0D"))
        val glowArgb = heroBitmap?.let { extractReadableAccentColor(it).toArgb() }
            ?: Color.parseColor("#6E6E6E")
        val glowAlphaArgb = Color.argb(
            96,
            Color.red(glowArgb),
            Color.green(glowArgb),
            Color.blue(glowArgb)
        )

        val cardRect = RectF(56f, 56f, width - 56f, height - 56f)
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#181818")
            style = Paint.Style.FILL
        }
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                width / 2f,
                360f,
                520f,
                intArrayOf(glowAlphaArgb, Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#3B3B3B")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRoundRect(cardRect, 44f, 44f, cardPaint)
        canvas.save()
        val clipCardPath = Path().apply { addRoundRect(cardRect, 44f, 44f, Path.Direction.CW) }
        canvas.clipPath(clipCardPath)
        canvas.drawRect(cardRect, glowPaint)
        canvas.restore()
        canvas.drawRoundRect(cardRect, 44f, 44f, borderPaint)

        val overlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B0B0B0")
            textSize = 28f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.14f
        }
        val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F5F5F5")
            textSize = 72f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#DFDFDF")
            textSize = 34f
            typeface = Typeface.SANS_SERIF
        }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9E9E9E")
            textSize = 26f
            typeface = Typeface.SANS_SERIF
        }

        var y = 148f
        canvas.drawText("ANYFY WRAPPED ${report.year}", 108f, y, overlinePaint)

        // Centered artwork block (or clean Anyfy emblem if heroBitmap is unavailable)
        val artSize = 290f
        val artLeft = (width - artSize) / 2f
        val artTop = 200f
        val artRect = RectF(artLeft, artTop, artLeft + artSize, artTop + artSize)
        if (heroBitmap != null) {
            val scale = min(artSize / heroBitmap.width.coerceAtLeast(1), artSize / heroBitmap.height.coerceAtLeast(1))
            val dstW = heroBitmap.width * scale
            val dstH = heroBitmap.height * scale
            val dstRect = RectF(
                artLeft + (artSize - dstW) / 2f,
                artTop + (artSize - dstH) / 2f,
                artLeft + (artSize + dstW) / 2f,
                artTop + (artSize + dstH) / 2f
            )
            canvas.save()
            val artClip = Path().apply {
                if (isCircularHero) addOval(artRect, Path.Direction.CW)
                else addRoundRect(artRect, 28f, 28f, Path.Direction.CW)
            }
            canvas.clipPath(artClip)
            canvas.drawBitmap(heroBitmap, null, dstRect, null)
            canvas.restore()
            val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(120, 255, 255, 255)
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            if (isCircularHero) canvas.drawOval(artRect, framePaint)
            else canvas.drawRoundRect(artRect, 28f, 28f, framePaint)
        } else {
            val placeholderFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#252525") }
            if (isCircularHero) canvas.drawOval(artRect, placeholderFill)
            else canvas.drawRoundRect(artRect, 28f, 28f, placeholderFill)
            val emblemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#888888")
                textSize = 84f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("A", width / 2f, artTop + artSize / 2f + 28f, emblemPaint)
        }

        y = artTop + artSize + 84f
        when (slideKind) {
            "TOTAL_TIME", "MONTHLY_TIMELINE" -> {
                canvas.drawText("LISTENING RHYTHM", 108f, y, overlinePaint)
                y += 68f
                canvas.drawText("${report.totalMinutes} MIN", 108f, y, heroPaint)
                y += 52f
                canvas.drawText("${report.totalPlays} plays • ${report.activeDays} active days", 108f, y, bodyPaint)
                y += 48f
                canvas.drawText("Peak Hour: ${report.peakHourLabel}", 108f, y, bodyPaint)
                y += 48f
                canvas.drawText("Most Active: ${report.mostActiveDayLabel} • ${report.longestStreakDays}d streak", 108f, y, bodyPaint)
                y += 66f
                report.monthlyMinutes.filter { it.minutes > 0 }.take(5).forEach { m ->
                    canvas.drawText("${m.monthShort}: ${m.minutes} min (${m.plays} plays)", 108f, y, bodyPaint)
                    y += 44f
                }
            }
            "TOP_ARTIST", "TOP_ARTISTS" -> {
                canvas.drawText("TOP ARTISTS", 108f, y, overlinePaint)
                y += 60f
                canvas.drawText(report.topArtist?.title?.take(24) ?: "—", 108f, y, heroPaint.apply { textSize = 54f })
                y += 50f
                report.topArtist?.let {
                    canvas.drawText("${it.plays} plays • ${it.minutes} min", 108f, y, bodyPaint)
                    y += 62f
                }
                report.topArtists.drop(1).take(5).forEachIndexed { idx, a ->
                    canvas.drawText("#${idx + 2} ${a.title.take(28)} (${a.plays}x)", 108f, y, bodyPaint)
                    y += 46f
                }
            }
            "TOP_SONG", "TOP_5_SONGS" -> {
                canvas.drawText("TOP SONGS", 108f, y, overlinePaint)
                y += 60f
                val lead = report.topSongs.firstOrNull()
                if (lead != null) {
                    canvas.drawText(lead.title.take(24), 108f, y, heroPaint.apply { textSize = 50f })
                    y += 46f
                    canvas.drawText("${lead.subtitle} • ${lead.plays} plays", 108f, y, bodyPaint)
                    y += 62f
                }
                report.topSongs.drop(1).take(5).forEachIndexed { idx, s ->
                    canvas.drawText("#${idx + 2} ${s.title.take(26)} — ${s.subtitle.take(16)}", 108f, y, bodyPaint)
                    y += 46f
                }
            }
            "TOP_ALBUM" -> {
                canvas.drawText("TOP ALBUM", 108f, y, overlinePaint)
                y += 60f
                val alb = report.topAlbum
                canvas.drawText(alb?.title?.take(24) ?: "—", 108f, y, heroPaint.apply { textSize = 50f })
                y += 48f
                if (alb != null) {
                    canvas.drawText("${alb.subtitle} • ${alb.plays} plays (${alb.minutes} min)", 108f, y, bodyPaint)
                }
            }
            else -> {
                canvas.drawText("${report.totalMinutes} MIN", 108f, y, heroPaint)
                y += 50f
                canvas.drawText("${report.totalPlays} plays • ${report.activeDays} active days", 108f, y, bodyPaint)
                y += 64f
                canvas.drawText("TOP ARTIST", 108f, y, overlinePaint)
                y += 48f
                canvas.drawText(report.topArtist?.title?.take(26) ?: "—", 108f, y, heroPaint.apply { textSize = 46f })
                y += 64f
                canvas.drawText("TOP SONGS", 108f, y, overlinePaint)
                y += 46f
                report.topSongs.take(4).forEachIndexed { idx, song ->
                    canvas.drawText("${idx + 1}. ${song.title.take(26)} — ${song.subtitle.take(18)}", 108f, y, bodyPaint)
                    y += 44f
                }
                y += 38f
                canvas.drawText("${report.personaTitle} • Peak ${report.peakHourLabel}", 108f, y, mutedPaint)
            }
        }

        val footer = report.dataStartLabel.ifBlank { "Listener: ${userName.ifBlank { "Anyfy" }}" }
        canvas.drawText(footer, 108f, height - 104f, mutedPaint)
        return bitmap
    }

    fun renderMonthlyRecapBitmap(recap: MonthlyRecapReport, userName: String): Bitmap {
        val width = 900
        val height = 1120
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        canvas.drawColor(Color.parseColor("#101010"))
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1D1D1D")
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#383838")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRoundRect(48f, 48f, width - 48f, height - 48f, 36f, 36f, cardPaint)
        canvas.drawRoundRect(48f, 48f, width - 48f, height - 48f, 36f, 36f, borderPaint)

        val overlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9E9E9E")
            textSize = 26f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.14f
        }
        val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F5F5F5")
            textSize = 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D8D8D8")
            textSize = 28f
            typeface = Typeface.SANS_SERIF
        }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9E9E9E")
            textSize = 22f
            typeface = Typeface.SANS_SERIF
        }

        var y = 132f
        canvas.drawText("ANYFY MONTHLY RECAP", 96f, y, overlinePaint)
        y += 64f
        canvas.drawText(recap.monthLabel.uppercase(Locale.US), 96f, y, heroPaint)
        y += 50f
        canvas.drawText(
            "${recap.totalMinutes} min • ${recap.totalPlays} plays • ${recap.activeDays} days",
            96f,
            y,
            bodyPaint
        )
        y += 40f
        canvas.drawText(
            "Peak ${recap.peakHourLabel} • Most active: ${recap.mostActiveDayLabel}",
            96f,
            y,
            mutedPaint
        )

        y += 66f
        canvas.drawText("TOP TRACKS", 96f, y, overlinePaint)
        y += 42f
        recap.topTracks.take(6).forEachIndexed { idx, s ->
            canvas.drawText("${idx + 1}. ${s.title.take(30)} — ${s.subtitle.take(18)} (${s.plays}x)", 96f, y, bodyPaint)
            y += 42f
        }

        if (recap.topArtists.isNotEmpty()) {
            y += 32f
            canvas.drawText("TOP ARTISTS", 96f, y, overlinePaint)
            y += 42f
            recap.topArtists.take(3).forEachIndexed { idx, a ->
                canvas.drawText("${idx + 1}. ${a.title.take(28)} (${a.plays} plays)", 96f, y, bodyPaint)
                y += 40f
            }
        }

        canvas.drawText("Listener: ${userName.ifBlank { "Anyfy User" }}", 96f, height - 92f, mutedPaint)
        return bitmap
    }

    fun shareBitmap(context: Context, bitmap: Bitmap, filename: String, title: String): Boolean {
        return try {
            val sharesDir = File(context.cacheDir, "shares").apply { mkdirs() }
            val outFile = File(sharesDir, filename)
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            false
        }
    }
}
