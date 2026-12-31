package org.andhub.sms.core.sms

import java.io.OutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Encodes the same owner-selected rows and fields for preview, copy, and file export. */
object OwnerSmsExport {
    data class Row(
        val address: String?,
        val timestampMillis: Long,
        val direction: String,
        val simId: String?,
        val body: String,
    )

    private data class Field(val name: String, val value: (Row) -> String?)

    private val metadataFields = listOf(
        Field("address", Row::address),
        Field("timestamp") { Instant.ofEpochMilli(it.timestampMillis).toString() },
        Field("direction", Row::direction),
        Field("simId", Row::simId),
    )
    private val fieldsWithBody = metadataFields + Field("body", Row::body)

    fun json(rows: List<Row>, includeText: Boolean): String = buildString {
        appendJson(rows.asSequence(), fields(includeText))
    }

    fun write(format: String, rows: List<Row>, includeText: Boolean, output: OutputStream) {
        val bodyColumns = if (format == "xlsx" && includeText) {
            rows.maxOfOrNull { workbookBodyColumnCount(it.body) } ?: 1
        } else 1
        write(format, rows.asSequence(), includeText, output, bodyColumns)
    }

    /** Writes the selected format in a single pass and leaves [output] open for the caller. */
    fun write(format: String, rows: Sequence<Row>, includeText: Boolean, output: OutputStream, bodyColumns: Int = 1) {
        when (format) {
            "json" -> output.bufferedWriter(Charsets.UTF_8).apply {
                appendJson(rows, fields(includeText))
                flush()
            }
            "csv" -> writeCsv(rows, fields(includeText), output)
            "xlsx" -> writeWorkbook(rows, includeText, output, bodyColumns = bodyColumns)
            else -> throw IllegalArgumentException("Unsupported export format")
        }
    }

    private fun fields(includeText: Boolean) = if (includeText) fieldsWithBody else metadataFields

    private fun Appendable.appendJson(rows: Sequence<Row>, fields: List<Field>) {
        append('[')
        var hasRows = false
        for (row in rows) {
            if (hasRows) append(',')
            hasRows = true
            append("\n  {")
            fields.forEachIndexed { fieldIndex, field ->
                if (fieldIndex > 0) append(',')
                append("\n    ")
                appendJsonString(field.name)
                append(": ")
                val value = field.value(row)
                if (value == null) append("null") else appendJsonString(value)
            }
            append("\n  }")
        }
        if (hasRows) append('\n')
        append(']')
    }

    private fun Appendable.appendJsonString(value: String) {
        append('"')
        for (character in value) {
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                in '\u0000'..'\u001F' -> append("\\u").append(hex(character))
                else -> append(character)
            }
        }
        append('"')
    }

    private fun writeCsv(rows: Sequence<Row>, fields: List<Field>, output: OutputStream) {
        val writer = output.writer(Charsets.UTF_8).buffered()
        writer.write("\uFEFF")
        writer.appendCsvRow(fields.map(Field::name))
        for (row in rows) writer.appendCsvRow(fields.map { it.value(row).orEmpty() })
        writer.flush()
    }

    private fun Appendable.appendCsvRow(values: List<String>) {
        values.forEachIndexed { index, value ->
            if (index > 0) append(',')
            append('"')
            if (needsCsvTextPrefix(value)) append('\'')
            append(value.replace("\"", "\"\""))
            append('"')
        }
        append("\r\n")
    }

    private fun needsCsvTextPrefix(value: String): Boolean {
        val firstSignificant = value.firstOrNull { !it.isWhitespace() && !it.isISOControl() && it != '\uFEFF' }
        return value.firstOrNull()?.let { it in "\t\r\n" } == true ||
            firstSignificant?.let { it in "=+-@＝＋－＠" } == true
    }

    /** Lets the provider index count continuation columns without holding the message text. */
    fun workbookBodyColumnCount(body: String): Int {
        if (body.length <= MAX_CELL_LINE_BREAKS) return 1
        var count = 0
        forEachWorkbookBodyPart(body) { _, _ -> count++ }
        return count
    }

    private inline fun forEachWorkbookBodyPart(body: String, part: (start: Int, end: Int) -> Unit) {
        var start = 0
        var offset = 0
        var lineBreaks = 0
        while (offset < body.length) {
            val character = body[offset]
            val next = body.getOrNull(offset + 1)
            val paired = character == '\r' && next == '\n' ||
                character.isHighSurrogate() && next?.isLowSurrogate() == true
            val width = if (paired) 2 else 1
            val lineBreak = character == '\r' || character == '\n'
            if (offset - start + width > MAX_CELL_TEXT_LENGTH || lineBreak && lineBreaks == MAX_CELL_LINE_BREAKS) {
                part(start, offset)
                start = offset
                lineBreaks = 0
            }
            if (lineBreak) lineBreaks++
            offset += width
        }
        part(start, offset)
    }

    internal fun writeWorkbook(
        rows: Sequence<Row>,
        includeText: Boolean,
        output: OutputStream,
        rowLimit: Int = MAX_WORKSHEET_ROWS,
        bodyColumns: Int = 1,
    ) {
        require(rowLimit in 2..MAX_WORKSHEET_ROWS)
        require(bodyColumns in 1..(MAX_WORKSHEET_COLUMNS - metadataFields.size))
        val headers = fields(includeText).map(Field::name) +
            if (includeText) (2..bodyColumns).map { "body continued $it" } else emptyList()
        // The ZIP owns its compressor. The Android save destination belongs to the caller.
        val zipDestination = object : OutputStream() {
            override fun write(value: Int) = output.write(value)
            override fun write(bytes: ByteArray, offset: Int, length: Int) = output.write(bytes, offset, length)
        }
        ZipOutputStream(zipDestination).use { zip ->
            val entries = rows.iterator()
            var sheetCount = 0
            do {
                sheetCount++
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet$sheetCount.xml"))
                val worksheet = zip.bufferedWriter(Charsets.UTF_8)
                worksheet.append("<worksheet xmlns=\"$SPREADSHEET_NS\"><sheetData>")
                worksheet.appendWorksheetRow(1, headers)
                var rowNumber = 2
                while (rowNumber <= rowLimit && entries.hasNext()) {
                    val row = entries.next()
                    val values = metadataFields.mapTo(ArrayList<String>()) { it.value(row).orEmpty() }
                    if (includeText) {
                        forEachWorkbookBodyPart(row.body) { start, end ->
                            require(values.size < headers.size) { "Message text exceeds planned workbook columns" }
                            values.add(row.body.substring(start, end))
                        }
                    }
                    worksheet.appendWorksheetRow(rowNumber++, values)
                }
                worksheet.append("</sheetData></worksheet>")
                worksheet.flush()
                zip.closeEntry()
            } while (entries.hasNext())
            zip.writeEntry("[Content_Types].xml", contentTypes(sheetCount))
            zip.writeEntry("_rels/.rels", PACKAGE_RELATIONSHIPS)
            zip.writeEntry("xl/workbook.xml", workbook(sheetCount))
            zip.writeEntry("xl/_rels/workbook.xml.rels", workbookRelationships(sheetCount))
        }
    }

    private fun ZipOutputStream.writeEntry(name: String, xml: String) {
        putNextEntry(ZipEntry(name))
        write(xml.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun Appendable.appendWorksheetRow(number: Int, values: List<String>) {
        append("<row r=\"$number\">")
        values.forEachIndexed { column, value ->
            append("<c r=\"${worksheetColumn(column)}$number\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
            append(worksheetEscapes.replace(value) { match ->
                when (val character = match.value.single()) {
                    '&' -> "&amp;"
                    '<' -> "&lt;"
                    '>' -> "&gt;"
                    else -> "_x${hex(character)}_"
                }
            })
            append("</t></is></c>")
        }
        append("</row>")
    }

    private fun worksheetColumn(column: Int): String {
        if (column < 26) return ('A' + column).toString()
        return buildString {
            var index = column + 1
            while (index > 0) {
                index--
                append('A' + index % 26)
                index /= 26
            }
        }.reversed()
    }

    private fun hex(character: Char) = character.code.toString(16).padStart(4, '0')

    // SpreadsheetML escapes invalid XML characters, carriage returns, and literal escape markers.
    private val worksheetEscapes = Regex("_(?=x[0-9a-fA-F]{4}_)|[&<>\\x00-\\x08\\x0B-\\x0D\\x0E-\\x1F\\uFFFE\\uFFFF]")

    private const val SPREADSHEET_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val PACKAGE_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val OFFICE_REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val MAX_WORKSHEET_ROWS = 1_048_576
    private const val MAX_WORKSHEET_COLUMNS = 16_384
    private const val MAX_CELL_TEXT_LENGTH = 32_767
    private const val MAX_CELL_LINE_BREAKS = 253

    private fun contentTypes(sheetCount: Int) = buildString {
        append("""
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
        """.trimIndent())
        for (sheet in 1..sheetCount) {
            append("\n  <Override PartName=\"/xl/worksheets/sheet$sheet.xml\" " +
                "ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
        }
        append("\n</Types>")
    }

    private val PACKAGE_RELATIONSHIPS = """
        <Relationships xmlns="$PACKAGE_REL_NS">
          <Relationship Id="rId1" Type="$OFFICE_REL_NS/officeDocument" Target="xl/workbook.xml"/>
        </Relationships>
    """.trimIndent()

    private fun workbook(sheetCount: Int) = buildString {
        append("<workbook xmlns=\"$SPREADSHEET_NS\" xmlns:r=\"$OFFICE_REL_NS\"><sheets>")
        for (sheet in 1..sheetCount) {
            val name = if (sheet == 1) "Messages" else "Messages $sheet"
            append("<sheet name=\"$name\" sheetId=\"$sheet\" r:id=\"rId$sheet\"/>")
        }
        append("</sheets></workbook>")
    }

    private fun workbookRelationships(sheetCount: Int) = buildString {
        append("<Relationships xmlns=\"$PACKAGE_REL_NS\">")
        for (sheet in 1..sheetCount) {
            append("<Relationship Id=\"rId$sheet\" Type=\"$OFFICE_REL_NS/worksheet\" Target=\"worksheets/sheet$sheet.xml\"/>")
        }
        append("</Relationships>")
    }
}
