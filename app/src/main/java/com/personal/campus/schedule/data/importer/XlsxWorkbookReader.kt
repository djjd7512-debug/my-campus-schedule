package com.personal.campus.schedule.data.importer

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Lightweight pure-Kotlin OOXML (.xlsx) reader.
 * Uses only standard JDK ZIP + XML DOM APIs (Android API 26+ & JVM compatible, zero extra APK bloat).
 * Supports sharedStrings (plain & rich text), inlineStr, str, numeric cells, and mergeCells.
 * Enforces strict ZIP-bomb, path-traversal, XXE, and sheet/row/cell resource caps.
 */
object XlsxWorkbookReader {

    internal const val MAX_ENTRY_BYTES = 12 * 1024 * 1024 // 12 MB per XML entry
    internal const val MAX_TOTAL_UNCOMPRESSED_BYTES = 24 * 1024 * 1024 // 24 MB total across entries
    internal const val MAX_ZIP_ENTRIES = 300
    internal const val MAX_SHEETS = 20
    internal const val MAX_ROWS = 2_000
    internal const val MAX_COLS = 100
    internal const val MAX_CELLS_PER_SHEET = 30_000

    fun read(inputStream: InputStream): SpreadsheetWorkbook {
        val entries = HashMap<String, ByteArray>()
        var totalUncompressedBytes = 0
        var entryCount = 0
        ZipInputStream(inputStream).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ZIP_ENTRIES) {
                    throw IllegalArgumentException("Excel 压缩包条目数超出安全限制（上限 $MAX_ZIP_ENTRIES）")
                }
                val rawName = entry.name.orEmpty()
                if (rawName.contains("..") || rawName.contains('\\')) {
                    throw IllegalArgumentException("Excel 压缩包包含非法路径条目，已拒绝解析")
                }
                if (!entry.isDirectory) {
                    val normalizedName = rawName.trimStart('/')
                    if (normalizedName.endsWith(".xml") || normalizedName.endsWith(".rels")) {
                        val remainingBudget = (MAX_TOTAL_UNCOMPRESSED_BYTES - totalUncompressedBytes)
                            .coerceAtMost(MAX_ENTRY_BYTES)
                        if (remainingBudget <= 0) {
                            throw IllegalArgumentException("Excel 解压总体积超出安全限制（上限 24MB）")
                        }
                        val bytes = zis.readBytesLimited(remainingBudget)
                        totalUncompressedBytes += bytes.size
                        entries[normalizedName] = bytes
                    }
                }
                zis.closeEntry()
            }
        }

        if (entries.isEmpty()) {
            throw IllegalArgumentException("无法读取 .xlsx 文件：压缩包内容为空或文件已损坏")
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]
            ?.let { parseSharedStrings(it) }
            ?: emptyList()

        val relMap = entries["xl/_rels/workbook.xml.rels"]
            ?.let { parseWorkbookRels(it) }
            ?: emptyMap()

        val sheetDescriptors = entries["xl/workbook.xml"]
            ?.let { parseWorkbookSheets(it, relMap) }
            ?: emptyList()

        val sheets = ArrayList<SpreadsheetSheet>()
        if (sheetDescriptors.isNotEmpty()) {
            for ((sheetName, path) in sheetDescriptors.take(MAX_SHEETS)) {
                val xmlBytes = entries[path] ?: entries["xl/$path"] ?: continue
                sheets.add(parseWorksheet(sheetName, xmlBytes, sharedStrings))
            }
        } else {
            // Fallback: scan xl/worksheets/sheet*.xml in sorted order
            entries.keys
                .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sorted()
                .take(MAX_SHEETS)
                .forEachIndexed { idx, key ->
                    val xmlBytes = entries[key] ?: return@forEachIndexed
                    sheets.add(parseWorksheet("Sheet${idx + 1}", xmlBytes, sharedStrings))
                }
        }

        if (sheets.isEmpty()) {
            throw IllegalArgumentException("未在 .xlsx 文件中找到任何有效工作表")
        }
        return SpreadsheetWorkbook(sheets)
    }

    private fun ZipInputStream.readBytesLimited(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = read(buf)
            if (n <= 0) break
            total += n
            if (total > limit) {
                throw IllegalArgumentException("Excel 工作表体积超出安全限制")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun parseXml(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val doc = parseXml(bytes)
        val siNodes = doc.getElementsByTagName("si")
        val result = ArrayList<String>(siNodes.length)
        for (i in 0 until siNodes.length) {
            val si = siNodes.item(i) as? Element ?: continue
            result.add(extractAllTextTags(si))
        }
        return result
    }

    private fun parseWorkbookRels(bytes: ByteArray): Map<String, String> {
        val doc = parseXml(bytes)
        val relNodes = doc.getElementsByTagName("Relationship")
        val map = HashMap<String, String>()
        for (i in 0 until relNodes.length) {
            val el = relNodes.item(i) as? Element ?: continue
            val id = el.getAttribute("Id")
            val target = el.getAttribute("Target").trimStart('/')
            if (id.isNotEmpty() && target.isNotEmpty()) {
                val resolved = if (target.startsWith("xl/")) target else "xl/$target"
                map[id] = resolved
            }
        }
        return map
    }

    private fun parseWorkbookSheets(
        bytes: ByteArray,
        relMap: Map<String, String>
    ): List<Pair<String, String>> {
        val doc = parseXml(bytes)
        val sheetNodes = doc.getElementsByTagName("sheet")
        val result = ArrayList<Pair<String, String>>()
        for (i in 0 until sheetNodes.length) {
            val el = sheetNodes.item(i) as? Element ?: continue
            val name = el.getAttribute("name").ifBlank { "Sheet${i + 1}" }
            val rId = el.getAttribute("r:id").ifBlank { el.getAttribute("id") }
            val target = relMap[rId] ?: "xl/worksheets/sheet${i + 1}.xml"
            result.add(name to target)
        }
        return result
    }

    private fun parseWorksheet(
        sheetName: String,
        bytes: ByteArray,
        sharedStrings: List<String>
    ): SpreadsheetSheet {
        val doc = parseXml(bytes)
        val cells = HashMap<Pair<Int, Int>, String>()
        var maxRow = -1
        var maxCol = -1

        val rowNodes = doc.getElementsByTagName("row")
        if (rowNodes.length > MAX_ROWS) {
            throw IllegalArgumentException("Excel 工作表行数超出安全限制（上限 $MAX_ROWS 行）")
        }
        for (rIdx in 0 until rowNodes.length) {
            val rowEl = rowNodes.item(rIdx) as? Element ?: continue
            val explicitRow = rowEl.getAttribute("r").toIntOrNull()?.minus(1) ?: rIdx
            if (explicitRow < 0 || explicitRow >= MAX_ROWS) continue
            var fallbackCol = 0

            val children = rowEl.childNodes
            for (cIdx in 0 until children.length) {
                val node = children.item(cIdx)
                if (node.nodeType != Node.ELEMENT_NODE) continue
                val cellEl = node as Element
                if (cellEl.tagName != "c" && !cellEl.tagName.endsWith(":c")) continue

                val ref = cellEl.getAttribute("r")
                val coord = parseCellRef(ref) ?: (explicitRow to fallbackCol)
                val row = coord.first
                val col = coord.second
                fallbackCol = col + 1
                if (row < 0 || row >= MAX_ROWS || col < 0 || col >= MAX_COLS) continue

                val value = extractCellValue(cellEl, sharedStrings)
                if (value.isNotEmpty()) {
                    if (cells.size >= MAX_CELLS_PER_SHEET) {
                        throw IllegalArgumentException("Excel 单元格数量超出安全限制（上限 $MAX_CELLS_PER_SHEET）")
                    }
                    cells[row to col] = value
                }
                if (row > maxRow) maxRow = row
                if (col > maxCol) maxCol = col
            }
        }

        val mergedRegions = ArrayList<MergedRegion>()
        val mergeNodes = doc.getElementsByTagName("mergeCell")
        for (i in 0 until mergeNodes.length) {
            val el = mergeNodes.item(i) as? Element ?: continue
            val ref = el.getAttribute("ref")
            parseRangeRef(ref)?.let { region ->
                mergedRegions.add(region)
                if (region.endRow > maxRow) maxRow = region.endRow
                if (region.endCol > maxCol) maxCol = region.endCol
            }
        }

        return SpreadsheetSheet(
            name = sheetName,
            maxRow = maxRow,
            maxCol = maxCol,
            cells = cells,
            mergedRegions = mergedRegions
        )
    }

    private fun extractCellValue(cellEl: Element, sharedStrings: List<String>): String {
        val type = cellEl.getAttribute("t")
        return when (type) {
            "s" -> {
                val idx = findChildText(cellEl, "v")?.trim()?.toIntOrNull()
                if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
            }
            "inlineStr" -> {
                val isEl = findChildElement(cellEl, "is")
                if (isEl != null) extractAllTextTags(isEl) else ""
            }
            "str", "e" -> findChildText(cellEl, "v").orEmpty()
            "b" -> if (findChildText(cellEl, "v")?.trim() == "1") "TRUE" else "FALSE"
            else -> {
                // Numeric or untyped cell: strip trailing ".0" from integer section numbers
                val raw = findChildText(cellEl, "v").orEmpty()
                if (raw.endsWith(".0") && raw.substringBefore(".0").toIntOrNull() != null) {
                    raw.substringBefore(".0")
                } else {
                    raw
                }
            }
        }
    }

    private fun findChildElement(parent: Element, localName: String): Element? {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val el = node as Element
                if (el.tagName == localName || el.tagName.endsWith(":$localName")) {
                    return el
                }
            }
        }
        return null
    }

    private fun findChildText(parent: Element, localName: String): String? =
        findChildElement(parent, localName)?.textContent

    private fun extractAllTextTags(element: Element): String {
        val tNodes = element.getElementsByTagName("t")
        if (tNodes.length == 0) {
            return element.textContent.orEmpty()
        }
        val sb = StringBuilder()
        for (i in 0 until tNodes.length) {
            sb.append(tNodes.item(i).textContent.orEmpty())
        }
        return sb.toString()
    }

    internal fun parseCellRef(ref: String): Pair<Int, Int>? {
        if (ref.isBlank()) return null
        var col = 0
        var idx = 0
        while (idx < ref.length && ref[idx].isLetter()) {
            col = col * 26 + (ref[idx].uppercaseChar() - 'A' + 1)
            idx++
        }
        if (idx == 0 || idx >= ref.length) return null
        val row = ref.substring(idx).toIntOrNull() ?: return null
        return (row - 1) to (col - 1)
    }

    internal fun parseRangeRef(ref: String): MergedRegion? {
        val parts = ref.split(":")
        if (parts.size != 2) return null
        val start = parseCellRef(parts[0].trim()) ?: return null
        val end = parseCellRef(parts[1].trim()) ?: return null
        return MergedRegion(
            startRow = minOf(start.first, end.first),
            endRow = maxOf(start.first, end.first),
            startCol = minOf(start.second, end.second),
            endCol = maxOf(start.second, end.second)
        )
    }
}
