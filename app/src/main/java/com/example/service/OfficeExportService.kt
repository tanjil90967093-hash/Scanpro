package com.example.service

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.service.ai.OfficeExportFormat
import com.example.service.ai.StructuredOfficeContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure Kotlin OpenXML generator creating valid `.docx`, `.xlsx`, and `.pptx` ZIP archives
 * compatible with Microsoft Office, Google Docs/Sheets/Slides, and mobile document viewers.
 */
class OfficeExportService(private val context: Context) {

    private val officeDir: File
        get() = File(context.filesDir, "office_exports").apply { if (!exists()) mkdirs() }

    suspend fun exportToOfficeFile(
        content: StructuredOfficeContent,
        format: OfficeExportFormat,
        baseName: String
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = baseName.replace(Regex("[^A-Za-z0-9_-]"), "_")
                .take(40)
                .ifBlank { "ScanPro_Export" }
            val outFile = File(officeDir, "${safeName}_${System.currentTimeMillis()}.${format.extension}")
            val bytes = when (format) {
                OfficeExportFormat.WORD -> buildDocxBytes(content)
                OfficeExportFormat.EXCEL -> buildXlsxBytes(content)
                OfficeExportFormat.PPT -> buildPptxBytes(content)
            }
            FileOutputStream(outFile).use { it.write(bytes) }
            saveToDownloadsScopedStorage(outFile, format)
            outFile
        }
    }

    fun shareOfficeFile(file: File, format: OfficeExportFormat) {
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(
            Intent.createChooser(intent, "Share ${format.label}").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }

    fun openOfficeFile(file: File, format: OfficeExportFormat): Boolean {
        if (!file.exists()) return false
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, format.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun saveToDownloadsScopedStorage(file: File, format: OfficeExportFormat) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, format.mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ScanPro")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            resolver.openOutputStream(itemUri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
        }
    }

    companion object {
        fun xmlEscape(text: String): String {
            val sb = StringBuilder(text.length)
            for (ch in text) {
                when (ch) {
                    '&' -> sb.append("&amp;")
                    '<' -> sb.append("&lt;")
                    '>' -> sb.append("&gt;")
                    '"' -> sb.append("&quot;")
                    '\'' -> sb.append("&apos;")
                    else -> {
                        // Filter control chars illegal in XML 1.0
                        if (ch == '\t' || ch == '\n' || ch == '\r' || ch.code >= 0x20) {
                            sb.append(ch)
                        }
                    }
                }
            }
            return sb.toString()
        }

        fun columnLetters(zeroBasedIndex: Int): String {
            var n = zeroBasedIndex + 1
            val sb = StringBuilder()
            while (n > 0) {
                val rem = (n - 1) % 26
                sb.append(('A'.code + rem).toChar())
                n = (n - 1) / 26
            }
            return sb.reverse().toString()
        }

        fun buildDocxBytes(content: StructuredOfficeContent): ByteArray {
            val contentTypes = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                </Types>
            """.trimIndent()

            val rootRels = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
                </Relationships>
            """.trimIndent()

            val bodyBuilder = StringBuilder()
            // Title paragraph
            bodyBuilder.append(
                """
                <w:p>
                  <w:pPr><w:spacing w:after="200"/></w:pPr>
                  <w:r>
                    <w:rPr><w:b/><w:sz w:val="36"/><w:color w:val="0D7C66"/></w:rPr>
                    <w:t xml:space="preserve">${xmlEscape(content.title)}</w:t>
                  </w:r>
                </w:p>
                """.trimIndent()
            )
            content.paragraphs.forEach { para ->
                para.lines().forEach { line ->
                    bodyBuilder.append(
                        """
                        <w:p>
                          <w:pPr><w:spacing w:after="120" w:line="276" w:lineRule="auto"/></w:pPr>
                          <w:r>
                            <w:rPr><w:sz w:val="22"/></w:rPr>
                            <w:t xml:space="preserve">${xmlEscape(line)}</w:t>
                          </w:r>
                        </w:p>
                        """.trimIndent()
                    )
                }
            }

            val documentXml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    $bodyBuilder
                    <w:sectPr>
                      <w:pgSz w:w="11906" w:h="16838"/>
                      <w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/>
                    </w:sectPr>
                  </w:body>
                </w:document>
            """.trimIndent()

            return zipEntries(
                "[Content_Types].xml" to contentTypes,
                "_rels/.rels" to rootRels,
                "word/document.xml" to documentXml
            )
        }

        fun buildXlsxBytes(content: StructuredOfficeContent): ByteArray {
            val contentTypes = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
                </Types>
            """.trimIndent()

            val rootRels = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                </Relationships>
            """.trimIndent()

            val workbookRels = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
                </Relationships>
            """.trimIndent()

            val workbookXml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets>
                    <sheet name="Extracted Data" sheetId="1" r:id="rId1"/>
                  </sheets>
                </workbook>
            """.trimIndent()

            val stylesXml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <fonts count="2">
                    <font><sz val="11"/><name val="Calibri"/></font>
                    <font><b/><sz val="11"/><name val="Calibri"/></font>
                  </fonts>
                  <fills count="2">
                    <fill><patternFill patternType="none"/></fill>
                    <fill><patternFill patternType="solid"><fgColor rgb="FFE6F4F1"/></patternFill></fill>
                  </fills>
                  <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
                  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                  <cellXfs count="2">
                    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
                    <xf numFmtId="0" fontId="1" fillId="1" borderId="0" xfId="0" applyFont="1" applyFill="1"/>
                  </cellXfs>
                </styleSheet>
            """.trimIndent()

            val rowsBuilder = StringBuilder()
            val allRows = listOf(listOf(content.title)) + content.tableRows
            allRows.forEachIndexed { rowIdx, cols ->
                val rowNum = rowIdx + 1
                rowsBuilder.append("""<row r="$rowNum">""")
                cols.forEachIndexed { colIdx, cellValue ->
                    val cellRef = "${columnLetters(colIdx)}$rowNum"
                    val styleAttr = if (rowIdx <= 1) """ s="1"""" else ""
                    val numVal = cellValue.trim().replace(",", "").toDoubleOrNull()
                    if (numVal != null && rowIdx > 0 && cellValue.trim().all { it.isDigit() || it == '.' || it == '-' }) {
                        rowsBuilder.append("""<c r="$cellRef"$styleAttr><v>$numVal</v></c>""")
                    } else {
                        rowsBuilder.append("""<c r="$cellRef" t="inlineStr"$styleAttr><is><t xml:space="preserve">${xmlEscape(cellValue)}</t></is></c>""")
                    }
                }
                rowsBuilder.append("</row>")
            }

            val sheetXml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    $rowsBuilder
                  </sheetData>
                </worksheet>
            """.trimIndent()

            return zipEntries(
                "[Content_Types].xml" to contentTypes,
                "_rels/.rels" to rootRels,
                "xl/_rels/workbook.xml.rels" to workbookRels,
                "xl/workbook.xml" to workbookXml,
                "xl/styles.xml" to stylesXml,
                "xl/worksheets/sheet1.xml" to sheetXml
            )
        }

        fun buildPptxBytes(content: StructuredOfficeContent): ByteArray {
            val slides = content.slides.ifEmpty {
                listOf(content.title to listOf("Converted from ScanPro"))
            }

            val slideOverrides = slides.indices.joinToString("\n") { i ->
                """  <Override PartName="/ppt/slides/slide${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/>"""
            }

            val contentTypes = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
                  <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
                  <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
                  <Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>
                $slideOverrides
                </Types>
            """.trimIndent()

            val rootRels = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
                </Relationships>
            """.trimIndent()

            val presRelsEntries = slides.indices.joinToString("\n") { i ->
                """  <Relationship Id="rId${i + 2}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide${i + 1}.xml"/>"""
            }
            val presentationRels = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>
                $presRelsEntries
                </Relationships>
            """.trimIndent()

            val sldIdList = slides.indices.joinToString("\n") { i ->
                """    <p:sldId id="${256 + i}" r:id="rId${i + 2}"/>"""
            }
            val presentationXml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                  <p:sldMasterIdLst>
                    <p:sldMasterId id="2147483648" r:id="rId1"/>
                  </p:sldMasterIdLst>
                  <p:sldIdLst>
                $sldIdList
                  </p:sldIdLst>
                  <p:sldSz cx="12192000" cy="6858000"/>
                  <p:notesSz cx="6858000" cy="9144000"/>
                </p:presentation>
            """.trimIndent()

            val themeXml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="ScanProTheme">
                  <a:themeElements>
                    <a:clrScheme name="ScanPro">
                      <a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1>
                      <a:lt1><a:sysClr val="window" lastClr="FFFFFF"/></a:lt1>
                      <a:dk2><a:srgbClr val="111827"/></a:dk2>
                      <a:lt2><a:srgbClr val="F8FAFC"/></a:lt2>
                      <a:accent1><a:srgbClr val="0D7C66"/></a:accent1>
                      <a:accent2><a:srgbClr val="1E6CE8"/></a:accent2>
                      <a:accent3><a:srgbClr val="E67E22"/></a:accent3>
                      <a:accent4><a:srgbClr val="7C3AED"/></a:accent4>
                      <a:accent5><a:srgbClr val="10B981"/></a:accent5>
                      <a:accent6><a:srgbClr val="EF4444"/></a:accent6>
                      <a:hlink><a:srgbClr val="1E6CE8"/></a:hlink>
                      <a:folHlink><a:srgbClr val="7C3AED"/></a:folHlink>
                    </a:clrScheme>
                    <a:fontScheme name="ScanProFonts">
                      <a:majorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:majorFont>
                      <a:minorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:minorFont>
                    </a:fontScheme>
                    <a:fmtScheme name="ScanProFmt">
                      <a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst>
                      <a:lnStyleLst><a:ln w="9525"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln w="9525"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln><a:ln w="9525"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln></a:lnStyleLst>
                      <a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>
                      <a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst>
                    </a:fmtScheme>
                  </a:themeElements>
                </a:theme>
            """.trimIndent()

            val slideMasterRels = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
                  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
                </Relationships>
            """.trimIndent()

            val slideMasterXml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                  <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
                  <p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
                  <p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst>
                </p:sldMaster>
            """.trimIndent()

            val slideLayoutRels = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
                </Relationships>
            """.trimIndent()

            val slideLayoutXml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="titleAndBody">
                  <p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld>
                </p:sldLayout>
            """.trimIndent()

            val entries = mutableListOf(
                "[Content_Types].xml" to contentTypes,
                "_rels/.rels" to rootRels,
                "ppt/_rels/presentation.xml.rels" to presentationRels,
                "ppt/presentation.xml" to presentationXml,
                "ppt/theme/theme1.xml" to themeXml,
                "ppt/slideMasters/_rels/slideMaster1.xml.rels" to slideMasterRels,
                "ppt/slideMasters/slideMaster1.xml" to slideMasterXml,
                "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to slideLayoutRels,
                "ppt/slideLayouts/slideLayout1.xml" to slideLayoutXml
            )

            slides.forEachIndexed { idx, (slideTitle, bullets) ->
                val bulletParas = bullets.joinToString("\n") { line ->
                    """
                    <a:p>
                      <a:pPr marL="228600" indent="-228600"><a:buChar char="•"/></a:pPr>
                      <a:r><a:rPr lang="en-US" sz="2000"><a:solidFill><a:srgbClr val="1F2937"/></a:solidFill></a:rPr><a:t>${xmlEscape(line)}</a:t></a:r>
                    </a:p>
                    """.trimIndent()
                }
                val slideXml = """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                      <p:cSld>
                        <p:spTree>
                          <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
                          <p:grpSpPr/>
                          <p:sp>
                            <p:nvSpPr><p:cNvPr id="2" name="Title"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                            <p:spPr><a:xfrm><a:off x="685800" y="457200"/><a:ext cx="10820400" cy="1000000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr>
                            <p:txBody>
                              <a:bodyPr/>
                              <a:lstStyle/>
                              <a:p><a:r><a:rPr lang="en-US" sz="3200" b="1"><a:solidFill><a:srgbClr val="0D7C66"/></a:solidFill></a:rPr><a:t>${xmlEscape(slideTitle)}</a:t></a:r></a:p>
                            </p:txBody>
                          </p:sp>
                          <p:sp>
                            <p:nvSpPr><p:cNvPr id="3" name="Body"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>
                            <p:spPr><a:xfrm><a:off x="685800" y="1600200"/><a:ext cx="10820400" cy="4600000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr>
                            <p:txBody>
                              <a:bodyPr wrap="square"/>
                              <a:lstStyle/>
                              $bulletParas
                            </p:txBody>
                          </p:sp>
                        </p:spTree>
                      </p:cSld>
                    </p:sld>
                """.trimIndent()

                val slideRel = """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
                    </Relationships>
                """.trimIndent()

                entries += "ppt/slides/_rels/slide${idx + 1}.xml.rels" to slideRel
                entries += "ppt/slides/slide${idx + 1}.xml" to slideXml
            }

            return zipEntries(*entries.toTypedArray())
        }

        private fun zipEntries(vararg pairs: Pair<String, String>): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                for ((path, xml) in pairs) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(xml.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
            return out.toByteArray()
        }
    }
}
