package com.example.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Packages and shares the bundled PC Companion Server files (ZIP bundle or standalone Python script)
 * from APK assets via Android's native share sheet (WhatsApp, Telegram, Gmail, Nearby Share, etc.).
 */
object PcServerShareHelper {
    private const val ASSET_DIR = "pc-server"
    private const val ZIP_FILE_NAME = "DASMO_PC_Server_Kit.zip"
    private const val SCRIPT_FILE_NAME = "dasmo_pc_server.py"
    private val BUNDLE_FILES = listOf(
        "dasmo_pc_server.py",
        "Start-DasmoPcServer.bat",
        "README.md"
    )

    suspend fun shareServerKitZip(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val shareDir = File(context.cacheDir, "pc_server_share").apply { mkdirs() }
            val zipFile = File(shareDir, ZIP_FILE_NAME)

            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                for (name in BUNDLE_FILES) {
                    val entryPath = "DASMO_PC_Server/$name"
                    zos.putNextEntry(ZipEntry(entryPath))
                    context.assets.open("$ASSET_DIR/$name").use { input ->
                        input.copyTo(zos)
                    }
                    zos.closeEntry()
                }
            }

            withContext(Dispatchers.Main) {
                launchShareIntent(
                    context = context,
                    file = zipFile,
                    mimeType = "application/zip",
                    chooserTitle = "Send DASMO PC Server Kit",
                    subject = "DASMO PC Local Drive Server Kit",
                    message = "DASMO PC Local Drive Server:\n1. Extract this ZIP on your Windows PC\n2. Double-click Start-DasmoPcServer.bat (needs Python 3)\n3. Open DASMO app -> Sync -> PC Local Drive -> Auto-Discover PC and enter the 6-digit PIN."
                )
            }
        }
    }

    suspend fun sharePythonScriptOnly(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val shareDir = File(context.cacheDir, "pc_server_share").apply { mkdirs() }
            val scriptFile = File(shareDir, SCRIPT_FILE_NAME)

            context.assets.open("$ASSET_DIR/$SCRIPT_FILE_NAME").use { input ->
                FileOutputStream(scriptFile).use { output ->
                    input.copyTo(output)
                }
            }

            withContext(Dispatchers.Main) {
                launchShareIntent(
                    context = context,
                    file = scriptFile,
                    mimeType = "application/octet-stream",
                    chooserTitle = "Send dasmo_pc_server.py",
                    subject = "DASMO PC Server Script (dasmo_pc_server.py)",
                    message = "Run on your PC using Python 3:\npython dasmo_pc_server.py\n(or CMD headless: python dasmo_pc_server.py --headless --root \"D:\\DASMO_SCANS\")"
                )
            }
        }
    }

    private fun launchShareIntent(
        context: Context,
        file: File,
        mimeType: String,
        chooserTitle: String,
        subject: String,
        message: String
    ) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.provider",
            file
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, message)
            clipData = ClipData.newUri(context.contentResolver, subject, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }
}
