package com.personal.campus.schedule.data.importer

import jxl.Workbook
import jxl.WorkbookSettings
import java.io.InputStream

/**
 * Legacy BIFF8 (.xls) reader backed by JExcelApi.
 */
object XlsWorkbookReader {

    fun read(inputStream: InputStream): SpreadsheetWorkbook {
        val settings = WorkbookSettings().apply {
            encoding = "GBK"
            setSuppressWarnings(true)
        }
        val workbook = Workbook.getWorkbook(inputStream, settings)
        try {
            val sheets = workbook.sheets.map { sheet ->
                val cells = HashMap<Pair<Int, Int>, String>()
                val rows = sheet.rows
                val cols = sheet.columns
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
}
