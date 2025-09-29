package com.example.yoporth

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

// Note: Ensure BoundingBox.kt is also present and correct in your project

class OverlayViewGallery(context: Context?, attrs: AttributeSet?) : View(context, attrs) {

    private var results = listOf<BoundingBox>()
    private var boxPaint = Paint()
    private var textBackgroundPaint = Paint()
    private var textPaint = Paint()

    private var bounds = Rect()

    init {
        initPaints()
    }

    fun clear() {
        textPaint.reset()
        textBackgroundPaint.reset()
        boxPaint.reset()
        invalidate()
        initPaints()
    }

    private fun initPaints() {
        // Paints for the label text background and foreground
        textBackgroundPaint.color = Color.BLACK
        textBackgroundPaint.style = Paint.Style.FILL
        textBackgroundPaint.textSize = 50f

        textPaint.color = Color.WHITE
        textPaint.style = Paint.Style.FILL
        textPaint.textSize = 50f

        // Paint for the bounding box rectangle
        // NOTE: R.color.bounding_box_color must be defined in your app's resources (colors.xml)
        boxPaint.color = ContextCompat.getColor(context!!, R.color.bounding_box_color)
        boxPaint.strokeWidth = 8F
        boxPaint.style = Paint.Style.STROKE
    }

    override fun draw(canvas: Canvas) {
        super.draw(canvas)

        results.forEach {
            // Coordinates (it.x1, it.y1, etc.) are already scaled to screen pixels
            val left = it.x1
            val top = it.y1
            val right = it.x2
            val bottom = it.y2

            // Draw the bounding box
            canvas.drawRect(left, top, right, bottom, boxPaint)

            // Prepare text: Class name + Confidence (e.g., "pothole 95%")
            val confidencePercentage = "%.0f%%".format(it.cnf * 100)
            val drawableText = "${it.clsName} $confidencePercentage"

            // Get bounds of the text to draw the background rectangle
            textBackgroundPaint.getTextBounds(drawableText, 0, drawableText.length, bounds)
            val textWidth = bounds.width()
            val textHeight = bounds.height()

            // --- FIX FOR "None of the following candidates is applicable" error ---
            // Use maxOf to compare different numeric types (Float vs Int converted to Float)
            // Calculate text position, ensuring the text background is drawn just above the box.

            // Text box top edge should be at: top - textHeight - PADDING
            val textBoxTop = maxOf(
                top - textHeight - BOUNDING_RECT_TEXT_PADDING,
                0f // Clamp to 0 to ensure it doesn't go off the top edge of the view
            )

            // Text box bottom edge is the top edge of the bounding box (top coordinate)
            val textBoxBottom = top

            // Draw the text background rectangle
            canvas.drawRect(
                left,
                textBoxTop,
                left + textWidth + BOUNDING_RECT_TEXT_PADDING,
                textBoxBottom,
                textBackgroundPaint
            )

            // Draw the text (text is drawn using its baseline, so we offset from the bottom of the text box)
            canvas.drawText(
                drawableText,
                left + BOUNDING_RECT_TEXT_PADDING,
                textBoxBottom - BOUNDING_RECT_TEXT_PADDING, // Baseline position
                textPaint
            )

        }
    }

    fun setResults(boundingBoxes: List<BoundingBox>) {
        results = boundingBoxes
        // Request a redraw
        invalidate()
    }

    companion object {
        private const val BOUNDING_RECT_TEXT_PADDING = 8f // Changed to Float for consistency
    }
}
