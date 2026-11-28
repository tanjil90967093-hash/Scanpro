package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.OcrScript
import com.example.domain.model.PdfPageSize
import com.example.domain.model.ScanFilter
import com.example.domain.model.ThemeMode
import com.example.domain.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "scanpro_prefs")

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DEFAULT_PDF_SIZE = stringPreferencesKey("default_pdf_size")
        val DEFAULT_SCAN_FILTER = stringPreferencesKey("default_scan_filter")
        val DEFAULT_OCR_SCRIPT = stringPreferencesKey("default_ocr_script")
        val AUTO_RUN_OCR = booleanPreferencesKey("auto_run_ocr")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs ->
        UserPreferences(
            themeMode = prefs[Keys.THEME_MODE]?.let {
                runCatching { ThemeMode.valueOf(it) }.getOrNull()
            } ?: ThemeMode.SYSTEM,
            defaultPdfPageSize = prefs[Keys.DEFAULT_PDF_SIZE]?.let {
                runCatching { PdfPageSize.valueOf(it) }.getOrNull()
            } ?: PdfPageSize.A4,
            defaultScanFilter = prefs[Keys.DEFAULT_SCAN_FILTER]?.let {
                runCatching { ScanFilter.valueOf(it) }.getOrNull()
            } ?: ScanFilter.MAGIC_COLOR,
            defaultOcrScript = prefs[Keys.DEFAULT_OCR_SCRIPT]?.let {
                runCatching { OcrScript.valueOf(it) }.getOrNull()
            } ?: OcrScript.LATIN,
            autoRunOcrOnExport = prefs[Keys.AUTO_RUN_OCR] ?: true
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDefaultPdfPageSize(size: PdfPageSize) {
        context.dataStore.edit { it[Keys.DEFAULT_PDF_SIZE] = size.name }
    }

    suspend fun setDefaultScanFilter(filter: ScanFilter) {
        context.dataStore.edit { it[Keys.DEFAULT_SCAN_FILTER] = filter.name }
    }

    suspend fun setDefaultOcrScript(script: OcrScript) {
        context.dataStore.edit { it[Keys.DEFAULT_OCR_SCRIPT] = script.name }
    }

    suspend fun setAutoRunOcr(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_RUN_OCR] = enabled }
    }
}
