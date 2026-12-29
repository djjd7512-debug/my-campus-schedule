package com.personal.campus.schedule

import com.personal.campus.schedule.data.importer.ScheduleImporter
import com.personal.campus.schedule.util.WeekMaskUtils
import jxl.Workbook
import jxl.write.Label
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CcsutExcelParserTest {

    @Test
    fun parsesSyntheticXlsxWithInlineStrMultiCourseAndConsecutiveSections() {
        val xlsxBytes = buildSyntheticXlsx(useSharedStrings = false)
        val preview = ScheduleImporter.parseStream(ByteArrayInputStream(xlsxBytes), "synthetic_inline.xlsx")

        assertEquals("2026-2027学年第1学期", preview.detectedSemesterName)
        assertEquals("测试备注：周四补课说明", preview.sheetRemark)
        assertTrue(preview.warnings.isEmpty())
        assertEquals(4, preview.candidates.size)

        // Merged vertical 1-2 section (via duplicated adjacent rows)
        val math = preview.candidates.first { it.name == "高等数学" }
        assertEquals(1, math.dayOfWeek)
        assertEquals(1, math.startSection)
        assertEquals(2, math.endSection)
        assertEquals("张老师", math.teacher)
        assertEquals("7-北303", math.location)
        assertEquals("5-18周", WeekMaskUtils.format(math.weekMask))

        // Multi-course cell in Tuesday 3-4 with odd & discontinuous weeks
        val cs = preview.candidates.first { it.name == "计算机基础" }
        assertEquals(2, cs.dayOfWeek)
        assertEquals(3, cs.startSection)
        assertEquals(4, cs.endSection)
        assertEquals("1-15周(单)", WeekMaskUtils.format(cs.weekMask))

        val pe = preview.candidates.first { it.name == "体育1" }
        assertEquals(2, pe.dayOfWeek)
        assertEquals(3, pe.startSection)
        assertEquals(4, pe.endSection)
        assertEquals("C-操场", pe.location)
        assertEquals("6,10-16周", WeekMaskUtils.format(pe.weekMask))

        // Vertically merged cell (C5:C6 -> Wednesday 5-6)
        val eng = preview.candidates.first { it.name == "大学英语" }
        assertEquals(3, eng.dayOfWeek)
        assertEquals(5, eng.startSection)
        assertEquals(6, eng.endSection)
        assertEquals("4-北105", eng.location)
    }

    @Test
    fun parsesSyntheticXlsxWithSharedStrings() {
        val xlsxBytes = buildSyntheticXlsx(useSharedStrings = true)
        val preview = ScheduleImporter.parseStream(ByteArrayInputStream(xlsxBytes), "synthetic_shared.xlsx")
        assertEquals(4, preview.candidates.size)
        assertTrue(preview.warnings.isEmpty())
    }

    @Test
    fun parsesSyntheticLegacyXlsFile() {
        val baos = ByteArrayOutputStream()
        val wb = Workbook.createWorkbook(baos)
        val sheet = wb.createSheet("xskb", 0)
        sheet.addCell(Label(0, 1, "2026-2027学年第2学期 测试学生 课表"))
        sheet.addCell(Label(0, 3, "节次"))
        sheet.addCell(Label(1, 3, "星期一"))
        sheet.addCell(Label(2, 3, "星期二"))
        sheet.addCell(Label(3, 3, "星期三"))
        sheet.addCell(Label(0, 4, "1"))
        sheet.addCell(Label(0, 5, "2"))
        sheet.addCell(Label(1, 4, "数据结构\n\n李教授【1-16周】\n4-南201"))
        sheet.addCell(Label(1, 5, "数据结构\n\n李教授【1-16周】\n4-南201"))
        wb.write()
        wb.close()

        val preview = ScheduleImporter.parseStream(ByteArrayInputStream(baos.toByteArray()), "legacy.xls")
        assertEquals("2026-2027学年第2学期", preview.detectedSemesterName)
        assertEquals(1, preview.candidates.size)
        val c = preview.candidates[0]
        assertEquals("数据结构", c.name)
        assertEquals("李教授", c.teacher)
        assertEquals("4-南201", c.location)
        assertEquals(1, c.startSection)
        assertEquals(2, c.endSection)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCorruptedOrUnsupportedFileGracefully() {
        val bogus = "not an excel file".toByteArray()
        ScheduleImporter.parseStream(ByteArrayInputStream(bogus), "notes.txt")
    }

    private fun buildSyntheticXlsx(useSharedStrings: Boolean): ByteArray {
        val sharedStrings = ArrayList<String>()
        fun cellXml(ref: String, text: String): String {
            return if (useSharedStrings) {
                val idx = sharedStrings.size
                sharedStrings.add(text)
                """<c r="$ref" t="s"><v>$idx</v></c>"""
            } else {
                val escaped = text
                    .replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;")
                """<c r="$ref" t="inlineStr"><is><t>$escaped</t></is></c>"""
            }
        }

        val mathCell = "高等数学\n\n张老师【5-18周】\n7-北303\n"
        val multiCell = "计算机基础\n\n李老师【1-15周(单)】\n4-南506\n\n体育1\n\n王老师【6,10-16周】\nC-操场\n"
        val mergedCell = "大学英语\n\n周老师【2-16双周】\n4-北105"

        val sheetXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?>""")
            append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
            append("""<row r="2">${cellXml("A2", "2026-2027学年第1学期 示例 课表")}</row>""")
            append("""<row r="4">${cellXml("A4", "节次")}${cellXml("B4", "星期一")}${cellXml("C4", "星期二")}${cellXml("D4", "星期三")}</row>""")
            append("""<row r="5"><c r="A5" t="n"><v>1</v></c>${cellXml("B5", mathCell)}</row>""")
            append("""<row r="6"><c r="A6" t="n"><v>2</v></c>${cellXml("B6", mathCell)}</row>""")
            append("""<row r="7"><c r="A7" t="n"><v>3</v></c>${cellXml("C7", multiCell)}</row>""")
            append("""<row r="8"><c r="A8" t="n"><v>4</v></c>${cellXml("C8", multiCell)}</row>""")
            append("""<row r="9"><c r="A9" t="n"><v>5</v></c>${cellXml("D9", mergedCell)}</row>""")
            append("""<row r="10"><c r="A10" t="n"><v>6</v></c></row>""")
            append("""<row r="11">${cellXml("A11", "备注")}${cellXml("B11", "测试备注：周四补课说明")}</row>""")
            append("""</sheetData><mergeCells count="2"><mergeCell ref="D9:D10"/><mergeCell ref="B11:D11"/></mergeCells></worksheet>""")
        }

        val workbookXml = """<?xml version="1.0" encoding="UTF-8"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheets><sheet xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" name="xskb" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""

        val relsXml = """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
</Relationships>"""

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun put(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            put("xl/workbook.xml", workbookXml)
            put("xl/_rels/workbook.xml.rels", relsXml)
            put("xl/worksheets/sheet1.xml", sheetXml)
            if (useSharedStrings) {
                val sst = buildString {
                    append("""<?xml version="1.0" encoding="UTF-8"?>""")
                    append("""<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="${sharedStrings.size}" uniqueCount="${sharedStrings.size}">""")
                    for (s in sharedStrings) {
                        val esc = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                        append("<si><t>$esc</t></si>")
                    }
                    append("</sst>")
                }
                put("xl/sharedStrings.xml", sst)
            }
        }
        return baos.toByteArray()
    }
}
