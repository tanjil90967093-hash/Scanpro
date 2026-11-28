package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.ScanMode

private data class ToolEntry(
    val title: String,
    val description: String,
    val badge: String,
    val icon: ImageVector,
    val testTag: String,
    val onClick: () -> Unit
)

@Composable
fun ToolsScreen(
    onStartScan: (ScanMode) -> Unit,
    onImageToPdf: () -> Unit,
    onImportPdf: () -> Unit,
    onExtractOcr: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scanTools = listOf(
        ToolEntry(
            title = "Smart Document Scan",
            description = "Auto edge detection, perspective crop & multi-page PDF export",
            badge = "Scanner",
            icon = Icons.Filled.DocumentScanner,
            testTag = "tools_doc_scan",
            onClick = { onStartScan(ScanMode.DOCUMENT) }
        ),
        ToolEntry(
            title = "ID Card & Passport",
            description = "Guided aspect framing for IDs, driver licenses & passports",
            badge = "ID Mode",
            icon = Icons.Filled.Badge,
            testTag = "tools_id_scan",
            onClick = { onStartScan(ScanMode.ID_CARD) }
        ),
        ToolEntry(
            title = "Passport MRZ Frame",
            description = "Structured passport capture with B&W or Magic Color enhance",
            badge = "Travel",
            icon = Icons.Filled.MenuBook,
            testTag = "tools_passport_scan",
            onClick = { onStartScan(ScanMode.PASSPORT) }
        ),
        ToolEntry(
            title = "Receipt Scanner",
            description = "Tall thermal-receipt framing with high-contrast text clarity",
            badge = "Expense",
            icon = Icons.Filled.ReceiptLong,
            testTag = "tools_receipt_scan",
            onClick = { onStartScan(ScanMode.RECEIPT) }
        )
    )

    val pdfAndOcrTools = listOf(
        ToolEntry(
            title = "Image to PDF",
            description = "Import multiple gallery photos, crop & filter into one PDF",
            badge = "PDF Export",
            icon = Icons.Filled.PictureAsPdf,
            testTag = "tools_image_to_pdf",
            onClick = onImageToPdf
        ),
        ToolEntry(
            title = "Extract Text (OCR)",
            description = "On-device text extraction for Latin, Chinese, Devanagari, Japanese & Korean",
            badge = "Offline OCR",
            icon = Icons.Filled.TextFields,
            testTag = "tools_ocr_extract",
            onClick = onExtractOcr
        ),
        ToolEntry(
            title = "Import & Read PDF",
            description = "Open any external PDF in ScanPro reader and run OCR on its pages",
            badge = "Reader",
            icon = Icons.Filled.UploadFile,
            testTag = "tools_import_pdf",
            onClick = onImportPdf
        )
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 880.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column {
                    Text("Toolkit", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        text = "Every scanner, PDF export & offline OCR utility in one place",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item {
                Text(
                    text = "PDF & OCR Workflows",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            items(pdfAndOcrTools) { item ->
                ToolListCard(item)
            }

            item {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Specialized Capture Modes",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            items(scanTools) { item ->
                ToolListCard(item)
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun ToolListCard(entry: ToolEntry) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(entry.testTag)
            .clickable(onClick = entry.onClick),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = entry.icon,
                    contentDescription = entry.title,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(entry.title, style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = entry.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
