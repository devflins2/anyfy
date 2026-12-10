/*
 * Copyright (C) 2024–2026 Nguyễn Đức Tuấn Minh (maxrave-dev) <ndtminh2608@gmail.com>
 * Monochrome Shareable Lyric Card image export inspired by SimpMusic v2.7.0 (ShareLyricsSheet.kt).
 *
 * Licensed under the GNU General Public License Version 3.0 (GPL-3.0-only).
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *     https://www.gnu.org/licenses/gpl-3.0.html
 */

package com.example.ui.screens.lyrics

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.model.Track
import com.example.ui.screens.analytics.ReceiptBitmapExporter

object LyricCardExporter {

    fun renderLyricCardBitmap(track: Track, selectedLines: List<String>): Bitmap {
        val clipped = selectedLines.take(4).ifEmpty { listOf("♫") }
        val width = 900
        val padding = 88
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F5F5F5")
            textSize = 44f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val quoteBody = clipped.joinToString("\n\n")
        val layout = StaticLayout.Builder
            .obtain(quoteBody, 0, quoteBody.length, textPaint, width - padding * 2)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(6f, 1.05f)
            .build()

        val height = (padding * 2 + layout.height + 220).coerceIn(600, 1400)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        canvas.drawColor(Color.parseColor("#121212"))
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1D1D1D") }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#383838")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRoundRect(40f, 40f, width - 40f, height - 40f, 36f, 36f, cardPaint)
        canvas.drawRoundRect(40f, 40f, width - 40f, height - 40f, 36f, 36f, borderPaint)

        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9E9E9E")
            textSize = 24f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.12f
        }
        canvas.drawText("ANYFY LYRICS", padding.toFloat(), 110f, metaPaint)

        canvas.save()
        canvas.translate(padding.toFloat(), 165f)
        layout.draw(canvas)
        canvas.restore()

        val footerTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5E5E5")
            textSize = 30f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val footerArtistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9E9E9E")
            textSize = 24f
            typeface = Typeface.SANS_SERIF
        }
        val fy = height - 115f
        canvas.drawText(track.title.take(36), padding.toFloat(), fy, footerTitlePaint)
        canvas.drawText(track.artist.take(40), padding.toFloat(), fy + 36f, footerArtistPaint)

        return bitmap
    }

    fun shareLyricCard(context: Context, track: Track, selectedLines: List<String>): Boolean {
        val bmp = renderLyricCardBitmap(track, selectedLines)
        return ReceiptBitmapExporter.shareBitmap(
            context = context,
            bitmap = bmp,
            filename = "anyfy_lyric_${track.id.removePrefix("yt_")}.png",
            title = "Share Lyrics Card"
        )
    }
}
