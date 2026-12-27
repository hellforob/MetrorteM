package code.name.monkey.retromusic.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.format.DateFormat
import java.io.ByteArrayOutputStream
import java.util.Date

object ClockArtworkGenerator {

    fun generateClockBitmap(context: Context, size: Int = 512): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Fondo gris muy oscuro (#121212)
        canvas.drawColor(Color.parseColor("#121212"))

        val now = Date()
        val timePattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
        val timeText = DateFormat.format(timePattern, now).toString()
        val dateText = DateFormat.format("EEE d MMM", now).toString().uppercase()

        val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textSize = size * 0.38f
        }

        // Calculamos el ancho exacto de la hora para que la fecha ocupe lo mismo
        val targetWidth = timePaint.measureText(timeText)

        val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B0B0B0")
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textSize = 100f // Tamaño base para medir proporción
        }

        val baseDateWidth = datePaint.measureText(dateText)
        if (baseDateWidth > 0f) {
            // Ajusta el tamaño para igualar el ancho de la hora (limitado a 0.15f por si la fecha es muy corta)
            datePaint.textSize = minOf(100f * (targetWidth / baseDateWidth), size * 0.15f)
        }

        // Centrado pegado al borde superior
        val timeMetrics = timePaint.fontMetrics
        val timeCenterY = (size * 0.34f) - ((timeMetrics.ascent + timeMetrics.descent) / 2f)
        canvas.drawText(timeText, size / 2f, timeCenterY, timePaint)

        val dateMetrics = datePaint.fontMetrics
        val dateCenterY = (size * 0.65f) - ((dateMetrics.ascent + dateMetrics.descent) / 2f)
        canvas.drawText(dateText, size / 2f, dateCenterY, datePaint)

        return bitmap
    }

    fun generateClockByteArray(context: Context, size: Int = 512): ByteArray {
        val bitmap = generateClockBitmap(context, size)
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        bitmap.recycle()
        return stream.toByteArray()
    }
}
