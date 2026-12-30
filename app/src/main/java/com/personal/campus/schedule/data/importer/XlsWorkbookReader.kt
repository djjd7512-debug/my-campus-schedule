package com.personal.campus.schedule.data.importer

import jxl.Workbook
import jxl.WorkbookSettings
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Legacy BIFF8 (.xls) reader backed by JExcelApi with strict size and dimension safety caps.
 */
object XlsWorkbookReader {

    internal const val MAX_XLS_FILE_BYTES = 15 * 1024 * 1024 // 15 MB safety guard
    internal const val MAX_SHEETS = 20
    internal const val MAX_ROWS = 2_000
    internal const val MAX_COLS = 100

    fun read(inputStream: InputStream): SpreadsheetWorkbook {
        val rawBytes = readBounded(inputStream, MAX_XLS_FILE_BYTES)
        val settings = WorkbookSettings().apply {
            encoding = "GBK"
            setSuppressWarnings(true)
        }
        val workbook = Workbook.getWorkbook(ByteArrayInputStream(rawBytes), settings)
        try {
            val sheets = workbook.sheets.take(MAX_SHEETS).map { sheet ->
                val cells = HashMap<Pair<Int, Int>, String>()
                val rows = sheet.rows.coerceAtMost(MAX_ROWS)
                val cols = sheet.columns.coerceAtMost(MAX_COLS)
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val content = sheet.getCell(c, r)?.contents.orEmpty()
                        if (content.isNotEmpty()) {
                            cells[r to c] = content
                        }
                    }
                }
                val merges = sheet.mergedCells.map { range ->
                    MergedRegion(
                        startRow = range.topLeft.row,
                        endRow = range.bottomRight.row,
                        startCol = range.topLeft.column,
                        endCol = range.bottomRight.column
                    )
                }
                SpreadsheetSheet(
                    name = sheet.name.ifBlank { "Sheet" },
                    maxRow = (rows - 1).coerceAtLeast(0),
                    maxCol = (cols - 1).coerceAtLeast(0),
                    cells = cells,
                    mergedRegions = merges
                )
            }
            if (sheets.isEmpty()) {
                throw IllegalArgumentException("未在 .xls 文件中找到任何有效工作表")
            }
            return SpreadsheetWorkbook(sheets)
        } finally {
            workbook.close()
        }
    }

    private fun readBounded(inputStream: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = inputStream.read(buf)
            if (n <= 0) break
            total += n
            if (total > limit) {
                throw IllegalArgumentException("Excel (.xls) 文件体积超出安全限制（上限 15MB）")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
