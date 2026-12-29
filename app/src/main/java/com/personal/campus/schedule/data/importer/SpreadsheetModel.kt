package com.personal.campus.schedule.data.importer

data class MergedRegion(
    val startRow: Int,
    val endRow: Int,
    val startCol: Int,
    val endCol: Int
) {
    fun contains(row: Int, col: Int): Boolean =
        row in startRow..endRow && col in startCol..endCol

    fun isTopLeft(row: Int, col: Int): Boolean =
        row == startRow && col == startCol
}

data class SpreadsheetSheet(
    val name: String,
    val maxRow: Int,
    val maxCol: Int,
    val cells: Map<Pair<Int, Int>, String>,
    val mergedRegions: List<MergedRegion>
) {
    fun findMergedRegion(row: Int, col: Int): MergedRegion? =
        mergedRegions.firstOrNull { it.contains(row, col) }

    fun getRawValue(row: Int, col: Int): String =
        cells[row to col].orEmpty()

    fun getEffectiveValue(row: Int, col: Int): String {
        val direct = cells[row to col]
        if (!direct.isNullOrEmpty()) return direct
        val region = findMergedRegion(row, col)
        if (region != null) {
            return cells[region.startRow to region.startCol].orEmpty()
        }
        return ""
    }
}

data class SpreadsheetWorkbook(
    val sheets: List<SpreadsheetSheet>
)
