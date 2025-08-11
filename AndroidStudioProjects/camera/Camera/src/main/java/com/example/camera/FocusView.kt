package com.example.camera

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class FocusView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var xPos = 0f
    private var yPos = 0f
    private var visible = false
    private val paint = Paint().apply {
        color = Color.YELLOW
        style = Paint.Style.STROKE
        strokeWidth = 6f
        isAntiAlias = true
    }
    private val size = 120f

    fun show(x: Float, y: Float) {
        xPos = x
        yPos = y
        visible = true
        invalidate()
        // 1秒后自动隐藏
        Handler(Looper.getMainLooper()).postDelayed({
            visible = false
            invalidate()
        }, 1000)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (visible) {
            canvas.drawRect(
                xPos - size / 2, yPos - size / 2,
                xPos + size / 2, yPos + size / 2,
                paint
            )
        }
    }
}
