package com.personal.campus.schedule

import com.personal.campus.schedule.data.importer.ScheduleImporter
import com.personal.campus.schedule.domain.model.ImportPreviewResult
import com.personal.campus.schedule.util.DateTimeUtils
import com.personal.campus.schedule.util.WeekMaskUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.io.FileInputStream

/**
 * Local verification test against externally supplied real JWXT Excel files:
 * 1) Original unmodified JWXT export (-DoriginalExcelPath=...)
 * 2) AI-modified compatibility copy (-DmodifiedExcelPath=...)
 *
 * Does NOT embed or store any personal timetable data in source code.
 */
class RealExcelSampleVerificationTest {

    @Test
    fun verifyOriginalJwxtExcelSample() {
        val path = System.getProperty("originalExcelPath")?.trim().orEmpty()
        Assume.assumeTrue("Skipping original JWXT sample test (no -DoriginalExcelPath set)", path.isNotEmpty())

        val preview = parseAndPrint("ORIGINAL JWXT", path)

        assertTrue("Expected zero parse warnings, got: ${preview.warnings}", preview.warnings.isEmpty())
        assertEquals("2026-2027学年第1学期", preview.detectedSemesterName)
        assertNull("Original JWXT remark cell is blank/newline only", preview.sheetRemark)
        assertEquals("Original JWXT sample should parse 28 merged course sessions", 28, preview.candidates.size)
        assertValidCandidates(preview)
    }

    @Test
    fun verifyModifiedCompatibilityExcelSample() {
        val path = System.getProperty("modifiedExcelPath")?.trim().orEmpty()
        Assume.assumeTrue("Skipping modified sample test (no -DmodifiedExcelPath set)", path.isNotEmpty())

        val preview = parseAndPrint("MODIFIED COMPATIBILITY", path)

        assertTrue("Expected zero parse warnings, got: ${preview.warnings}", preview.warnings.isEmpty())
        assertEquals("2026-2027学年第1学期", preview.detectedSemesterName)
        assertNotNull("Modified sample contains remark text", preview.sheetRemark)
        assertEquals("Modified sample should parse 29 merged course sessions (28 + 1 makeup)", 29, preview.candidates.size)
        assertValidCandidates(preview)
    }

    @Test
    fun verifyDiffBetweenOriginalAndModifiedSamples() {
        val origPath = System.getProperty("originalExcelPath")?.trim().orEmpty()
        val modPath = System.getProperty("modifiedExcelPath")?.trim().orEmpty()
        Assume.assumeTrue(
            "Skipping diff test (need both -DoriginalExcelPath and -DmodifiedExcelPath)",
            origPath.isNotEmpty() && modPath.isNotEmpty()
        )

        val orig = FileInputStream(File(origPath)).use { ScheduleImporter.parseStream(it, File(origPath).name) }
        val mod = FileInputStream(File(modPath)).use { ScheduleImporter.parseStream(it, File(modPath).name) }

        val origKeys = orig.candidates.map { it.semanticKey() }.toSet()
        val modKeys = mod.candidates.map { it.semanticKey() }.toSet()

        val addedInMod = mod.candidates.filter { it.semanticKey() !in origKeys }
        val removedInMod = orig.candidates.filter { it.semanticKey() !in modKeys }

        assertEquals("Original courses should all remain present in modified sample", 0, removedInMod.size)
        assertEquals("Exactly 1 makeup session added in modified sample", 1, addedInMod.size)

        val makeup = addedInMod.first()
        assertEquals(4, makeup.dayOfWeek)
        assertEquals(5, makeup.startSection)
        assertEquals(6, makeup.endSection)
        assertEquals("17周", WeekMaskUtils.format(makeup.weekMask))
    }

    private fun parseAndPrint(label: String, path: String): ImportPreviewResult {
        val file = File(path)
        assertTrue("Excel file does not exist: $path", file.exists())
        val preview = FileInputStream(file).use { stream ->
            ScheduleImporter.parseStream(stream, file.name)
        }
        println("=== $label VERIFICATION (${file.name}) ===")
        println("Semester=${preview.detectedSemesterName}, MaxWeek=${preview.detectedMaxWeek}, Count=${preview.candidates.size}")
        println("Remark=${preview.sheetRemark}")
        println("Warnings=${preview.warnings}")
        preview.candidates.forEachIndexed { idx, c ->
            println(
                String.format(
                    "%2d. %s %d-%d节 | %s | 教师:%s | 地点:%s | 周次:%s",
                    idx + 1,
                    DateTimeUtils.dayOfWeekShortLabel(c.dayOfWeek),
                    c.startSection,
                    c.endSection,
                    c.name,
                    c.teacher,
                    c.location,
                    WeekMaskUtils.format(c.weekMask)
                )
            )
        }
        return preview
    }

    private fun assertValidCandidates(preview: ImportPreviewResult) {
        assertTrue("All parsed courses must have non-empty name", preview.candidates.all { it.name.isNotBlank() })
        assertTrue("All parsed courses must have valid weekMask", preview.candidates.all { it.weekMask != 0L })
        assertTrue(
            "All parsed courses must have valid day 1..7 and section 1..10",
            preview.candidates.all { it.dayOfWeek in 1..7 && it.startSection in 1..10 && it.endSection in it.startSection..10 }
        )
        val uniqueKeys = preview.candidates.map { it.semanticKey() }.toSet()
        assertEquals("No duplicate entries should exist inside single parse result", preview.candidates.size, uniqueKeys.size)
    }
}
