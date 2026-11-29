package com.chaldea.autopilot.vision

/**
 * Pure-Kotlin OCR text/digit parser for FGO battle HUD, NP bars, and Support skills.
 * Cleanly parses noisy OCR strings across NA and JP layouts and runs natively in JVM tests.
 */
object BattleTextParser {

    private val hpRegex = Regex("(?:HP[:\\s]*)?(\\d[\\d,\\s.]{0,12}\\d|\\d+)", RegexOption.IGNORE_CASE)
    private val waveRegex = Regex("(\\d+)\\s*/\\s*(\\d+)")
    private val npPercentRegex = Regex("(\\d{1,3})\\s*%")
    private val digitsRegex = Regex("\\d+")

    fun parseEnemyHp(raw: String): Long? {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        val match = hpRegex.find(cleaned) ?: return null
        val digitsOnly = match.groupValues[1].replace(Regex("[,\\s.]"), "")
        val hp = digitsOnly.toLongOrNull() ?: return null
        return if (hp > 0L) hp else null
    }

    fun parseWaveCounter(raw: String): Pair<Int, Int>? {
        val match = waveRegex.find(raw) ?: return null
        val current = match.groupValues[1].toIntOrNull() ?: return null
        val total = match.groupValues[2].toIntOrNull() ?: return null
        if (current !in 1..10 || total !in 1..10 || current > total) return null
        return current to total
    }

    fun parseNpPercent(raw: String): Int? {
        val match = npPercentRegex.find(raw) ?: digitsRegex.find(raw) ?: return null
        val value = match.groupValues.last().toIntOrNull() ?: return null
        return if (value in 0..300) value else null
    }

    fun isMaxSkillLevels(raw: String): Boolean {
        val levels = digitsRegex.findAll(raw).mapNotNull { it.value.toIntOrNull() }.toList()
        if (levels.size < 3) return false
        return levels.take(3).all { it == 10 }
    }
}
