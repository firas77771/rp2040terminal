package com.example.picoterm

import android.content.Context
import android.graphics.*
import android.view.View

class Vt100View(context: Context, private val reply: (String) -> Unit) : View(context) {
    var cols = 80
        private set
    var rows = 40
        private set
    private data class Cell(val ch: Char = ' ', val fg: Int = 7, val bg: Int = 0,
                            val underline: Boolean = false)
    private fun blankRow() = Array(cols) { Cell() }
    private val screen = MutableList(rows) { blankRow() }
    private var x = 0
    private var y = 0
    private var top = 0
    private var bottom = rows - 1
    private var wrap = false
    private var fg = 7
    private var bg = 0
    private var bold = false
    private var underline = false
    private var inverse = false
    private var saved = 0 to 0
    private var state = 0   // 0 text, 1 ESC, 2 CSI, 3 charset
    private val args = StringBuilder()
    private val colors = intArrayOf(
        Color.BLACK, 0xFFCD3131.toInt(), 0xFF0DBC79.toInt(), 0xFFE5E510.toInt(),
        0xFF2472C8.toInt(), 0xFFBC3FBC.toInt(), 0xFF11A8CD.toInt(), 0xFFCCCCCC.toInt(),
        Color.GRAY, Color.RED, Color.GREEN, Color.YELLOW,
        Color.BLUE, Color.MAGENTA, Color.CYAN, Color.WHITE)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }

    // Changing the size clears the screen
    fun resize(newCols: Int, newRows: Int) {
        cols = newCols.coerceIn(20, 200)
        rows = newRows.coerceIn(5, 100)
        screen.clear()
        repeat(rows) { screen.add(blankRow()) }
        x = 0; y = 0; top = 0; bottom = rows - 1
        wrap = false
        saved = 0 to 0
        requestLayout()
        invalidate()
    }

    fun feed(data: String) {
        data.forEach { put(it) }
        invalidate()
    }

    private fun put(c: Char) {
        if (c == '\u001b') { state = 1; return }
        if (c < ' ') {
            when (c) {
                '\r' -> { x = 0; wrap = false }
                '\n', '\u000b', '\u000c' -> lineFeed()
                '\b' -> { if (x > 0) x--; wrap = false }
                '\t' -> x = minOf((x / 8 + 1) * 8, cols - 1)
            }
            return
        }
        when (state) {
            1 -> escape(c)
            2 -> if (c in '@'..'~') { state = 0; csi(c) } else if (args.length < 32) args.append(c)
            3 -> state = 0
            else -> print(c)
        }
    }

    private fun print(c: Char) {
        if (wrap) { x = 0; lineFeed() }
        var f = if (bold && fg < 8) fg + 8 else fg
        var b = bg
        if (inverse) f = b.also { b = f }
        screen[y][x] = Cell(c, f, b, underline)
        if (x < cols - 1) x++ else wrap = true
    }

    private fun lineFeed() {
        wrap = false
        if (y == bottom) scroll(1) else if (y < rows - 1) y++
    }

    private fun scroll(n: Int) {
        if (n > 0) { screen.removeAt(top); screen.add(bottom, blankRow()) }
        else { screen.removeAt(bottom); screen.add(top, blankRow()) }
    }

    private fun move(col: Int, row: Int) {
        x = col.coerceIn(0, cols - 1)
        y = row.coerceIn(0, rows - 1)
        wrap = false
    }

    private fun escape(c: Char) {
        state = 0
        when (c) {
            '[' -> { args.clear(); state = 2 }
            '(', ')', '#' -> state = 3
            '7' -> saved = x to y
            '8' -> move(saved.first, saved.second)
            'D' -> lineFeed()
            'E' -> { x = 0; lineFeed() }
            'M' -> if (y == top) scroll(-1) else move(x, y - 1)
            'c' -> {
                for (i in 0 until rows) screen[i] = blankRow()
                move(0, 0); top = 0; bottom = rows - 1; sgr(0)
            }
        }
    }

    private fun csi(c: Char) {
        if (args.startsWith("?")) return   // private modes are ignored
        val p = args.split(';').map { (it.toIntOrNull() ?: 0).coerceIn(0, 999) }
        val a = p[0]
        val n = maxOf(a, 1)
        when (c) {
            'A' -> move(x, y - n)
            'B' -> move(x, y + n)
            'C' -> move(x + n, y)
            'D' -> move(x - n, y)
            'H', 'f' -> move(maxOf(p.getOrElse(1) { 1 }, 1) - 1, n - 1)
            'J' -> {
                val at = y * cols + x
                erase(if (a == 0) at else 0, if (a == 1) at else rows * cols - 1)
            }
            'K' -> {
                val start = y * cols
                erase(if (a == 0) start + x else start,
                      if (a == 1) start + x else start + cols - 1)
            }
            'm' -> p.forEach { sgr(it) }
            'r' -> {
                val t = n - 1
                val b = (p.getOrNull(1)?.takeIf { it > 0 } ?: rows) - 1
                if (t < b && b < rows) { top = t; bottom = b; move(0, 0) }
            }
            'n' -> if (a == 6) reply("\u001b[${y + 1};${x + 1}R") else if (a == 5) reply("\u001b[0n")
            'c' -> reply("\u001b[?1;0c")
        }
    }

    private fun erase(from: Int, to: Int) {
        for (i in from..to) screen[i / cols][i % cols] = Cell(bg = bg)
    }

    private fun sgr(n: Int) {
        when (n) {
            0 -> { fg = 7; bg = 0; bold = false; underline = false; inverse = false }
            1 -> bold = true
            4 -> underline = true
            7 -> inverse = true
            22 -> bold = false
            24 -> underline = false
            27 -> inverse = false
            in 30..37 -> fg = n - 30
            39 -> fg = 7
            in 40..47 -> bg = n - 40
            49 -> bg = 0
        }
    }

    private fun cellSize(width: Int): Pair<Float, Float> {
        paint.textSize = 100f
        paint.textSize = 100f * width / (cols * paint.measureText("M"))
        return width.toFloat() / cols to paint.fontSpacing
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (cellSize(width).second * rows).toInt() + 1)
    }

    override fun onDraw(canvas: Canvas) {
        val (w, h) = cellSize(width)
        canvas.drawColor(Color.BLACK)
        for (r in 0 until rows) for (i in 0 until cols) {
            val cell = screen[r][i]
            val cursor = r == y && i == x
            paint.color = colors[if (cursor) 7 else cell.bg]
            canvas.drawRect(i * w, r * h, (i + 1) * w, (r + 1) * h, paint)
            paint.color = colors[if (cursor) 0 else cell.fg]
            paint.isUnderlineText = cell.underline
            canvas.drawText(cell.ch.toString(), i * w, r * h - paint.ascent(), paint)
        }
    }
}
