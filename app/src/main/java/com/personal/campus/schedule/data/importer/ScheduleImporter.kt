package com.personal.campus.schedule.data.importer

import com.personal.campus.schedule.domain.model.ImportPreviewResult
import java.io.BufferedInputStream
import java.io.InputStream

/**
 * Unified Excel schedule reader supporting both `.xlsx` (OOXML) and `.xls` (BIFF8),
 * detecting format by file magic bytes first and file extension second.
 */
object ScheduleImporter {

    fun parseStream(inputStream: InputStream, fileName: String): ImportPreviewResult {
        val buffered = BufferedInputStream(inputStream)
        buffered.mark(16)
        val header = ByteArray(8)
        val readCount = buffered.read(header)
        buffered.reset()

        val isZipMagic = readCount >= 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte()
        val isOle2Magic = readCount >= 4 &&
            header[0] == 0xD0.toByte() &&
            header[1] == 0xCF.toByte() &&
            header[2] == 0x11.toByte() &&
            header[3] == 0xE0.toByte()

        val workbook = when {
            isZipMagic -> XlsxWorkbookReader.read(buffered)
            isOle2Magic -> XlsWorkbookReader.read(buffered)
            fileName.endsWith(".xlsx", ignoreCase = true) -> XlsxWorkbookReader.read(buffered)
            fileName.endsWith(".xls", ignoreCase = true) -> XlsWorkbookReader.read(buffered)
            else -> throw IllegalArgumentException("不支持的文件格式，请选择 .xlsx 或 .xls 课表文件")
        }

        return CcsutScheduleExcelParser.parse(workbook, fileName)
    }
}
