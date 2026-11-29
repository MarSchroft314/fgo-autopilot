package com.chaldea.autopilot.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.chaldea.autopilot.viewport.GameViewport
import com.chaldea.autopilot.viewport.RegionBounds
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

enum class SnipTemplateKey(val fileName: String, val displayLabel: String) {
    ATTACK_BUTTON("attack_button.png", "Attack Button (Skill Phase)"),
    RESULT_NEXT("result_next.png", "Result Next Button"),
    REPEAT_BUTTON("repeat_button.png", "Quest Repeat Button"),
    APPLE_DIALOG("apple_dialog.png", "Apple Refill Header"),
    SUPPORT_HEADER("support_header.png", "Support List Header")
}

/**
 * Built-in Screen Snipper & Template Store.
 * Allows users on ANY phone resolution (NA or JP) to snip reference UI elements
 * directly from their live screen without needing external asset downloads.
 */
class TemplateSnipper(private val context: Context) {

    private val templateDir: File by lazy {
        File(context.filesDir, "snip_templates").apply { mkdirs() }
    }

    private val memoryCache = mutableMapOf<SnipTemplateKey, Bitmap>()

    fun saveTemplateFromScreen(
        fullFrame: Bitmap,
        viewport: GameViewport,
        key: SnipTemplateKey,
        region: RegionBounds
    ): Boolean {
        val bounds = viewport.toPixelBounds(region, fullFrame.width, fullFrame.height)
        val cropW = bounds[2] - bounds[0]
        val cropH = bounds[3] - bounds[1]
        if (cropW <= 4 || cropH <= 4) return false

        val cropped = Bitmap.createBitmap(fullFrame, bounds[0], bounds[1], cropW, cropH)
        val scaled = Bitmap.createScaledBitmap(cropped, 48, 48, true)
        if (cropped !== scaled) cropped.recycle()

        val outFile = File(templateDir, key.fileName)
        FileOutputStream(outFile).use { fos ->
            scaled.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        memoryCache[key] = scaled
        return true
    }

    fun hasTemplate(key: SnipTemplateKey): Boolean {
        return memoryCache.containsKey(key) || File(templateDir, key.fileName).exists()
    }

    fun clearAllTemplates() {
        memoryCache.clear()
        templateDir.listFiles()?.forEach { it.delete() }
    }

    /**
     * Computes normalized pixel similarity [0.0 .. 1.0] between a region of the live frame
     * and the user's snipped template. Returns null if the user hasn't snipped this key yet.
     */
    fun matchRegion(
        fullFrame: Bitmap,
        viewport: GameViewport,
        key: SnipTemplateKey,
        region: RegionBounds
    ): Double? {
        val template = loadTemplate(key) ?: return null
        val bounds = viewport.toPixelBounds(region, fullFrame.width, fullFrame.height)
        val cropW = bounds[2] - bounds[0]
        val cropH = bounds[3] - bounds[1]
        if (cropW <= 4 || cropH <= 4) return null

        val crop = Bitmap.createBitmap(fullFrame, bounds[0], bounds[1], cropW, cropH)
        val sample = Bitmap.createScaledBitmap(crop, template.width, template.height, true)
        if (crop !== sample) crop.recycle()

        val similarity = computeColorSimilarity(template, sample)
        sample.recycle()
        return similarity
    }

    private fun loadTemplate(key: SnipTemplateKey): Bitmap? {
        memoryCache[key]?.let { return it }
        val file = File(templateDir, key.fileName)
        if (!file.exists()) return null
        val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
        memoryCache[key] = bmp
        return bmp
    }

    private fun computeColorSimilarity(a: Bitmap, b: Bitmap): Double {
        val w = a.width
        val h = a.height
        val pxA = IntArray(w * h)
        val pxB = IntArray(w * h)
        a.getPixels(pxA, 0, w, 0, 0, w, h)
        b.getPixels(pxB, 0, w, 0, 0, w, h)

        var totalDiff = 0L
        for (i in pxA.indices) {
            val c1 = pxA[i]
            val c2 = pxB[i]
            val dr = abs(((c1 shr 16) and 0xFF) - ((c2 shr 16) and 0xFF))
            val dg = abs(((c1 shr 8) and 0xFF) - ((c2 shr 8) and 0xFF))
            val db = abs((c1 and 0xFF) - (c2 and 0xFF))
            totalDiff += (dr + dg + db)
        }
        val maxDiff = pxA.size.toDouble() * 3.0 * 255.0
        return 1.0 - (totalDiff / maxDiff)
    }
}
