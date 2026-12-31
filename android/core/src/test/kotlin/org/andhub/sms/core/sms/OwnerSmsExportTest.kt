package org.andhub.sms.core.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class OwnerSmsExportTest {
    @Test
    fun jsonPreviewAndFileMatchAndOmitMessageTextByDefault() {
        val row = sample.copy(address = null, simId = null)
        val metadata = OwnerSmsExport.json(listOf(row), includeText = false)
        assertEquals(
            """
                [
                  {
                    "address": null,
                    "timestamp": "2024-01-01T00:00:00Z",
                    "direction": "incoming",
                    "simId": null
                  }
                ]
            """.trimIndent(),
            metadata,
        )
        val withText = OwnerSmsExport.json(listOf(row), includeText = true)
        assertTrue(withText.contains(""""body": "ሰላም, \"sample\"\\\r\n\tsecond line""""))
        assertEquals(withText, export("json", listOf(row)).decodeToString())
    }

    @Test
    fun csvQuotesUnicodeAndMultilineFieldsAndNeutralizesFormulaPrefixes() {
        val rows = listOf(sample, sample.copy(address = "0012", body = " \t＝1+2"))
        assertEquals(
            "\uFEFF\"address\",\"timestamp\",\"direction\",\"simId\",\"body\"\r\n" +
                "\"'+0012\",\"2024-01-01T00:00:00Z\",\"incoming\",\"2\",\"ሰላም, \"\"sample\"\"\\\r\n\tsecond line\"\r\n" +
                "\"0012\",\"2024-01-01T00:00:00Z\",\"incoming\",\"2\",\"' \t＝1+2\"\r\n",
            export("csv", rows).decodeToString(),
        )
        assertFalse(export("csv", rows, includeText = false).decodeToString().contains("\"body\""))
    }

    @Test
    fun workbookUsesLiteralTextCellsAndKeepsPhoneLikeValuesAndFormulaText() {
        val rows = listOf(sample, sample.copy(address = "0012", body = "=1+2&<thing>_x000D_"))
        val workbook = unzip(export("xlsx", rows))
        assertEquals(
            setOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "xl/worksheets/sheet1.xml"),
            workbook.keys,
        )
        val worksheet = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
            ByteArrayInputStream(workbook.getValue("xl/worksheets/sheet1.xml")),
        )
        assertEquals(3, worksheet.getElementsByTagName("row").length)
        assertEquals(0, worksheet.getElementsByTagName("f").length)
        val cells = worksheet.getElementsByTagName("c")
        val values = (0 until cells.length).associate { index ->
            val cell = cells.item(index)
            assertEquals("inlineStr", cell.attributes.getNamedItem("t").nodeValue)
            cell.attributes.getNamedItem("r").nodeValue to cell.textContent
        }
        assertEquals("+0012", values["A2"])
        assertEquals("0012", values["A3"])
        assertEquals("2024-01-01T00:00:00Z", values["B2"])
        assertEquals("ሰላም, \"sample\"\\_x000d_\n\tsecond line", values["E2"])
        assertEquals("=1+2&<thing>_x005f_x000D_", values["E3"])

        val metadata = unzip(export("xlsx", rows, includeText = false)).getValue("xl/worksheets/sheet1.xml")
        assertFalse(metadata.decodeToString().contains("<t xml:space=\"preserve\">body</t>"))
    }

    @Test
    fun longBodyRoundTripsThroughAllFormatsAndExcelContinuationColumns() {
        val start = "ሰ".repeat(32_766) + "\uD83D\uDE42"
        val end = "\r\n" + "\n".repeat(253 * 27) + "=literal _x000D_ \uD83D\uDE80"
        val body = start + "x".repeat(65_536 - start.length - end.length) + end
        val bodyColumns = OwnerSmsExport.workbookBodyColumnCount(body)
        val rows = listOf(sample, sample.copy(body = body))
        val worksheetXml = ByteArrayOutputStream().use { output ->
            OwnerSmsExport.write("xlsx", rows.asSequence().constrainOnce(), true, output, bodyColumns)
            unzip(output.toByteArray()).getValue("xl/worksheets/sheet1.xml")
        }
        val worksheet = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
            ByteArrayInputStream(worksheetXml),
        )
        val cells = worksheet.getElementsByTagName("c")
        val references = (0 until cells.length).map { cells.item(it).attributes.getNamedItem("r").nodeValue }
        val worksheetRows = worksheet.getElementsByTagName("row")
        assertEquals(3, worksheetRows.length)
        val headings = worksheetRows.item(0).childNodes
        assertEquals(4 + bodyColumns, headings.length)
        assertEquals("body", headings.item(4).textContent)
        assertEquals("body continued 2", headings.item(5).textContent)
        assertTrue("AA3" in references)
        assertEquals(5, worksheetRows.item(1).childNodes.length)
        val longRow = worksheetRows.item(2).childNodes
        val chunks = (4 until longRow.length).map { decodeSpreadsheetText(longRow.item(it).textContent) }
        assertEquals(bodyColumns, chunks.size)
        assertEquals("ሰ".repeat(32_766), chunks.first())
        assertTrue(chunks[1].startsWith("\uD83D\uDE42"))
        assertTrue(chunks.none { it.length > 32_767 || it.count { char -> char == '\n' } > 253 })
        assertEquals(body, chunks.joinToString(""))
        assertEquals(0, worksheet.getElementsByTagName("f").length)

        val expectedJsonBody = body.replace("\r", "\\r").replace("\n", "\\n")
        assertTrue(export("json", rows).decodeToString().contains("\"body\": \"$expectedJsonBody\""))
        assertTrue(export("csv", rows).decodeToString().contains("\"$body\"\r\n"))
        val metadata = unzip(export("xlsx", rows, includeText = false)).getValue("xl/worksheets/sheet1.xml")
        assertFalse(metadata.decodeToString().contains("body continued"))
    }

    @Test
    fun workbookCellBoundariesAndInsufficientPlannedColumnsAreChecked() {
        assertEquals(1, OwnerSmsExport.workbookBodyColumnCount("x".repeat(32_767)))
        assertEquals(2, OwnerSmsExport.workbookBodyColumnCount("x".repeat(32_768)))
        assertEquals(1, OwnerSmsExport.workbookBodyColumnCount("\n".repeat(253)))
        assertEquals(2, OwnerSmsExport.workbookBodyColumnCount("\r\n".repeat(254)))
        val rows = listOf(sample.copy(body = "x".repeat(32_768)))
        assertThrows(IllegalArgumentException::class.java) { export("xlsx", rows.asSequence()) }
        val workbook = unzip(ByteArrayOutputStream().use { output ->
            OwnerSmsExport.write("xlsx", rows, true, output)
            output.toByteArray()
        })
        val sheet = workbook.getValue("xl/worksheets/sheet1.xml").decodeToString()
        assertTrue(sheet.contains("body continued 2"))
        assertTrue(sheet.contains("<c r=\"F2\" t=\"inlineStr\"><is><t xml:space=\"preserve\">x</t>"))
    }

    @Test
    fun streamsAllRowsInOrderBeyondTheOldScanAndResultLimits() {
        val rowCount = 12_003
        val ids = (0 until rowCount).toList()
        val cases = mapOf(
            "json" to Regex("\"address\": \"fixture-(\\d+)\""),
            "csv" to Regex("\"fixture-(\\d+)\","),
            "xlsx" to Regex("<t xml:space=\"preserve\">fixture-(\\d+)</t>"),
        )
        for ((format, identity) in cases) {
            val rows = sequence {
                repeat(rowCount) { index -> yield(sample.copy(address = "fixture-$index")) }
            }.constrainOnce()
            val bytes = export(format, rows, includeText = false)
            val document = if (format == "xlsx") {
                unzip(bytes).getValue("xl/worksheets/sheet1.xml").decodeToString()
            } else {
                bytes.decodeToString()
            }
            assertEquals(format, ids, identity.findAll(document).map { it.groupValues[1].toInt() }.toList())
        }
    }

    @Test
    fun workbookContinuesOnTheNextSheetAndRepeatsHeader() {
        val rows = sequence {
            repeat(7) { index -> yield(sample.copy(address = "fixture-$index")) }
        }.constrainOnce()
        val workbook = ByteArrayOutputStream().use { output ->
            OwnerSmsExport.writeWorkbook(rows, includeText = false, output, rowLimit = 4)
            unzip(output.toByteArray())
        }
        val identity = Regex("<t xml:space=\"preserve\">fixture-(\\d+)</t>")
        val workbookXml = workbook.getValue("xl/workbook.xml").decodeToString()
        val relationships = workbook.getValue("xl/_rels/workbook.xml.rels").decodeToString()
        val contentTypes = workbook.getValue("[Content_Types].xml").decodeToString()
        val worksheets = workbook.keys.filter { it.startsWith("xl/worksheets/") }
        val expectedGroups = listOf(listOf(0, 1, 2), listOf(3, 4, 5), listOf(6))
        assertEquals(3, worksheets.size)
        expectedGroups.forEachIndexed { index, expected ->
            val sheet = index + 1
            val name = "worksheets/sheet$sheet.xml"
            val document = workbook.getValue("xl/$name").decodeToString()
            assertTrue(document.contains("<row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t xml:space=\"preserve\">address</t>"))
            assertTrue(workbookXml.contains("sheetId=\"$sheet\" r:id=\"rId$sheet\""))
            assertTrue(relationships.contains("Target=\"$name\""))
            assertTrue(contentTypes.contains("PartName=\"/xl/$name\""))
            assertEquals(expected, identity.findAll(document).map { it.groupValues[1].toInt() }.toList())
        }
    }

    private fun export(format: String, rows: List<OwnerSmsExport.Row>, includeText: Boolean = true): ByteArray =
        export(format, rows.asSequence(), includeText)

    private fun export(format: String, rows: Sequence<OwnerSmsExport.Row>, includeText: Boolean = true): ByteArray {
        val output = object : ByteArrayOutputStream() {
            override fun close() = error("The formatter closed the caller's stream")
        }
        OwnerSmsExport.write(format, rows, includeText, output)
        return output.toByteArray()
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> = buildMap {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                put(entry.name, zip.readBytes())
                entry = zip.nextEntry
            }
        }
    }

    private fun decodeSpreadsheetText(text: String): String = Regex("_x([0-9a-fA-F]{4})_").replace(text) {
        it.groupValues[1].toInt(16).toChar().toString()
    }

    private val sample = OwnerSmsExport.Row(
        address = "+0012",
        timestampMillis = 1_704_067_200_000,
        direction = "incoming",
        simId = "2",
        body = "ሰላም, \"sample\"\\\r\n\tsecond line",
    )
}
