package com.example.worker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.data.AppDatabase
import com.example.data.DocumentEntity
import com.example.data.LocalPcSecureStorage
import com.example.data.LocalPcServerSpec
import com.example.data.SettingsRepository
import com.example.data.StorageBackendMode
import com.example.network.GoogleDriveClient
import com.example.network.LocalPcDriveClient
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide upload coordination so foreground ViewModel retries and background WorkManager
 * sweeps never upload the same DocumentEntity simultaneously.
 */
object DriveSyncCoordination {
    val inFlightDocIds: MutableSet<Int> = Collections.synchronizedSet(mutableSetOf())
    val isWorkerRunning: AtomicBoolean = AtomicBoolean(false)
}

/**
 * Schedules or cancels OS-managed WorkManager sync for pending Google Drive uploads so failed
 * scans finish uploading automatically even after the user closes the app or reboots the device.
 */
object DriveAutoSyncScheduler {
    const val UNIQUE_WORK_NAME = "dasmo_pending_drive_auto_sync"

    fun enqueuePendingSync(context: Context, initialDelaySec: Long = 15L) {
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<DriveAutoSyncWorker>()
                .setConstraints(constraints)
                .setInitialDelay(initialDelaySec.coerceAtLeast(0L), TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                .build()

            val policy = if (DriveSyncCoordination.isWorkerRunning.get()) {
                ExistingWorkPolicy.APPEND_OR_REPLACE
            } else {
                ExistingWorkPolicy.REPLACE
            }

            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, policy, request)
        } catch (e: Exception) {
            android.util.Log.w("DriveAutoSyncScheduler", "Failed to enqueue WorkManager sync: ${e.message}")
        }
    }

    fun cancelPendingSync(context: Context) {
        try {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(UNIQUE_WORK_NAME)
        } catch (e: Exception) {
            android.util.Log.w("DriveAutoSyncScheduler", "Failed to cancel WorkManager sync: ${e.message}")
        }
    }
}

/**
 * Background CoroutineWorker that wakes up automatically once Android detects an active internet
 * connection, uploads any locally queued/failed documents to Google Drive, and updates Room DB.
 */
class DriveAutoSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!DriveSyncCoordination.isWorkerRunning.compareAndSet(false, true)) {
            return@withContext Result.retry()
        }

        try {
            val settingsRepository = SettingsRepository(applicationContext)
            val activeMode = settingsRepository.storageBackendMode.first()

            val database = AppDatabase.getInstance(applicationContext)
            val allDocs = database.documentDao().getAllDocuments().first()
            val pendingPassportPrefs =
                applicationContext.getSharedPreferences("passport_pending_targets", Context.MODE_PRIVATE)
            val pendingUploadPrefs =
                applicationContext.getSharedPreferences("pending_upload_targets", Context.MODE_PRIVATE)

            val eligibleDocs = allDocs.filter { doc ->
                if (doc.isUploaded) return@filter false
                val isPassportDoc = doc.documentType.startsWith("Passport", ignoreCase = true)
                if (isPassportDoc && !pendingPassportPrefs.contains(doc.fileName)) {
                    return@filter false
                }
                val isExplicitTargetToolDoc = doc.documentType.equals("Compressed PDF", ignoreCase = true) ||
                    doc.documentType.equals("Compressed Image", ignoreCase = true) ||
                    doc.documentType.equals("Print Studio", ignoreCase = true)
                if (isExplicitTargetToolDoc && !pendingUploadPrefs.contains(doc.fileName)) {
                    return@filter false
                }
                resolveLocalFileForRetry(doc) != null
            }

            if (eligibleDocs.isEmpty()) {
                return@withContext Result.success()
            }

            val actionableDocs = eligibleDocs.filter { it.id !in DriveSyncCoordination.inFlightDocIds }
            if (actionableDocs.isEmpty()) {
                return@withContext Result.retry()
            }

            if (activeMode == StorageBackendMode.LOCAL_PC) {
                var pcConfig = settingsRepository.localPcConfig.first()
                val pcCreds = LocalPcSecureStorage.loadCredentials(applicationContext)
                if (!pcConfig.isConfiguredAndPaired || pcCreds == null) {
                    return@withContext Result.success()
                }
                val pcDefaultFolderId = settingsRepository.pcFolderId.first().ifBlank { LocalPcServerSpec.ROOT_FOLDER_ID }
                val pcDefaultFolderName = settingsRepository.pcFolderName.first().ifBlank { pcConfig.rootLabel }
                val targetSubfolder = settingsRepository.targetSubfolder.first().trim()
                val pcPassportFolderId = settingsRepository.pcPassportFolderId.first()
                val pcPassportFolderName = settingsRepository.pcPassportFolderName.first()
                var cachedPcSubId: String? = null
                var syncedCount = 0
                var hasTransientFailures = false

                suspend fun <T> withPcReconnect(block: suspend (com.example.data.LocalPcServerConfig) -> T): T {
                    return com.example.network.LocalPcDiscoveryManager.runWithAutoReconnect(
                        context = applicationContext,
                        settingsRepository = settingsRepository,
                        initialConfig = pcConfig,
                        onReconnected = { updated -> pcConfig = updated },
                        block = block
                    )
                }

                for (doc in actionableDocs) {
                    if (!DriveSyncCoordination.inFlightDocIds.add(doc.id)) continue
                    try {
                        val file = resolveLocalFileForRetry(doc) ?: continue
                        val isPdf = doc.fileName.endsWith(".pdf", ignoreCase = true) ||
                            file.name.endsWith(".pdf", ignoreCase = true)
                        val mimeType = if (isPdf) "application/pdf" else "image/jpeg"
                        val isPassportDoc = doc.documentType.startsWith("Passport", ignoreCase = true)
                        val savedPendingRaw = if (isPassportDoc) {
                            pendingPassportPrefs.getString(doc.fileName, null)
                        } else {
                            pendingUploadPrefs.getString(doc.fileName, null)
                        }
                        val parsedParts = savedPendingRaw?.split("|", limit = 2)
                        val uploadParentId: String
                        val builtPcPath: String

                        if (isPassportDoc) {
                            val rawFirst = parsedParts?.getOrNull(0)?.trim().orEmpty()
                            val customName = parsedParts?.getOrNull(1)?.takeIf { it.isNotBlank() }
                                ?: pcPassportFolderName?.takeIf { it.isNotBlank() }
                            if (rawFirst.startsWith("PC_SUBFOLDER:")) {
                                val subSpec = rawFirst.removePrefix("PC_SUBFOLDER:")
                                val baseParentId = LocalPcServerSpec.sanitizeRelativePath(
                                    subSpec.substringBefore(":", pcDefaultFolderId)
                                ) ?: pcDefaultFolderId
                                val pendingSubName = subSpec.substringAfter(":", "").trim()
                                uploadParentId = if (pendingSubName.isNotEmpty()) {
                                    withPcReconnect { cfg ->
                                        LocalPcDriveClient.getOrCreateFolder(cfg, pcCreds, pendingSubName, baseParentId)
                                    } ?: baseParentId
                                } else {
                                    baseParentId
                                }
                            } else {
                                val rawCustom = rawFirst.removePrefix("PC:").takeIf { it.isNotBlank() && !it.startsWith("SUBFOLDER:") }
                                val customId = rawCustom?.let { LocalPcServerSpec.sanitizeRelativePath(it) }
                                    ?: pcPassportFolderId?.takeIf { it.isNotBlank() }
                                uploadParentId = customId ?: pcDefaultFolderId
                            }
                            builtPcPath = LocalPcServerSpec.buildDisplayPath(
                                mode = StorageBackendMode.LOCAL_PC,
                                pcServerName = pcConfig.displayName,
                                folderName = customName ?: pcDefaultFolderName
                            )
                        } else if (!parsedParts.isNullOrEmpty() && parsedParts[0].startsWith("PC_SUBFOLDER:")) {
                            val subSpec = parsedParts[0].removePrefix("PC_SUBFOLDER:")
                            val baseParentId = LocalPcServerSpec.sanitizeRelativePath(
                                subSpec.substringBefore(":", pcDefaultFolderId)
                            ) ?: pcDefaultFolderId
                            val pendingSubName = subSpec.substringAfter(":", "").trim()
                            uploadParentId = if (pendingSubName.isNotEmpty()) {
                                withPcReconnect { cfg ->
                                    LocalPcDriveClient.getOrCreateFolder(cfg, pcCreds, pendingSubName, baseParentId)
                                } ?: baseParentId
                            } else {
                                baseParentId
                            }
                            val customName = parsedParts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: pcDefaultFolderName
                            builtPcPath = LocalPcServerSpec.buildDisplayPath(
                                mode = StorageBackendMode.LOCAL_PC,
                                pcServerName = pcConfig.displayName,
                                folderName = customName
                            )
                        } else if (!parsedParts.isNullOrEmpty() && parsedParts[0].startsWith("PC:")) {
                            uploadParentId = LocalPcServerSpec.sanitizeRelativePath(
                                parsedParts[0].removePrefix("PC:")
                            ) ?: pcDefaultFolderId
                            val customName = parsedParts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: pcDefaultFolderName
                            builtPcPath = LocalPcServerSpec.buildDisplayPath(
                                mode = StorageBackendMode.LOCAL_PC,
                                pcServerName = pcConfig.displayName,
                                folderName = customName
                            )
                        } else if (targetSubfolder.isNotEmpty()) {
                            val subId = cachedPcSubId ?: withPcReconnect { cfg ->
                                LocalPcDriveClient.getOrCreateFolder(
                                    config = cfg,
                                    creds = pcCreds,
                                    name = targetSubfolder,
                                    parentId = pcDefaultFolderId
                                )
                            }?.also { cachedPcSubId = it } ?: pcDefaultFolderId
                            uploadParentId = subId
                            builtPcPath = LocalPcServerSpec.buildDisplayPath(
                                mode = StorageBackendMode.LOCAL_PC,
                                pcServerName = pcConfig.displayName,
                                folderName = pcDefaultFolderName,
                                subFolderName = targetSubfolder
                            )
                        } else {
                            uploadParentId = pcDefaultFolderId
                            builtPcPath = LocalPcServerSpec.buildDisplayPath(
                                mode = StorageBackendMode.LOCAL_PC,
                                pcServerName = pcConfig.displayName,
                                folderName = pcDefaultFolderName
                            )
                        }

                        val uploaded = withPcReconnect { cfg ->
                            LocalPcDriveClient.uploadFile(
                                config = cfg,
                                creds = pcCreds,
                                file = file,
                                mimeType = mimeType,
                                fileName = doc.fileName,
                                parentId = uploadParentId
                            )
                        }
                        if (uploaded) {
                            if (isPassportDoc) {
                                pendingPassportPrefs.edit().remove(doc.fileName).apply()
                            }
                            pendingUploadPrefs.edit().remove(doc.fileName).apply()
                            database.documentDao().updateDocument(
                                doc.copy(
                                    isUploaded = true,
                                    drivePath = builtPcPath,
                                    timestamp = System.currentTimeMillis()
                                )
                            )
                            syncedCount++
                        } else {
                            hasTransientFailures = true
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        android.util.Log.w("DriveAutoSyncWorker", "Background PC upload failed for ${doc.fileName}: ${e.message}")
                        hasTransientFailures = true
                    } finally {
                        DriveSyncCoordination.inFlightDocIds.remove(doc.id)
                    }
                }

                if (syncedCount > 0) {
                    showBackgroundSyncSuccessNotification(syncedCount, isLocalPc = true)
                }
                return@withContext if (hasTransientFailures) Result.retry() else Result.success()
            }

            val email = settingsRepository.googleEmail.first()
            if (email.isNullOrBlank()) {
                return@withContext Result.success()
            }

            var accessToken = try {
                fetchDriveToken(email)
            } catch (_: UserRecoverableAuthException) {
                return@withContext Result.failure()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                android.util.Log.w("DriveAutoSyncWorker", "Token fetch failed transiently: ${e.message}")
                return@withContext Result.retry()
            }

            val defaultFolderId = settingsRepository.driveFolderId.first().ifBlank { "root" }
            val defaultFolderName = settingsRepository.driveFolderName.first() ?: "My Drive"
            val targetSubfolder = settingsRepository.targetSubfolder.first().trim()
            val passportDefaultFolderId = settingsRepository.passportDriveFolderId.first()
            val passportDefaultFolderName = settingsRepository.passportDriveFolderName.first()
            var cachedSubfolderId: String? = null

            var syncedCount = 0
            var hasTransientFailures = false

            for (doc in actionableDocs) {
                if (!DriveSyncCoordination.inFlightDocIds.add(doc.id)) {
                    continue
                }
                try {
                    val file = resolveLocalFileForRetry(doc) ?: continue
                    val isPdf = doc.fileName.endsWith(".pdf", ignoreCase = true) ||
                        file.name.endsWith(".pdf", ignoreCase = true)
                    val mimeType = if (isPdf) "application/pdf" else "image/jpeg"
                    val isPassportDoc = doc.documentType.startsWith("Passport", ignoreCase = true)

                    val savedPendingRaw = if (isPassportDoc) {
                        pendingPassportPrefs.getString(doc.fileName, null)
                    } else {
                        pendingUploadPrefs.getString(doc.fileName, null)
                    }
                    val parsedParts = savedPendingRaw?.split("|", limit = 2)

                    val uploadParentId: String
                    val builtDrivePath: String

                    if (isPassportDoc) {
                        val rawFirst = parsedParts?.getOrNull(0)?.trim().orEmpty()
                        val customName = parsedParts?.getOrNull(1)?.takeIf { it.isNotBlank() }
                            ?: passportDefaultFolderName?.takeIf { it.isNotBlank() }
                        if (rawFirst.startsWith("SUBFOLDER:")) {
                            val subSpec = rawFirst.removePrefix("SUBFOLDER:")
                            val baseParentId = subSpec.substringBefore(":", defaultFolderId).ifBlank { defaultFolderId }
                            val pendingSubName = subSpec.substringAfter(":", "").trim()
                            uploadParentId = if (pendingSubName.isNotEmpty()) {
                                withSingleAuthRefresh(
                                    email = email,
                                    initialToken = accessToken,
                                    onTokenRefreshed = { accessToken = it }
                                ) { token ->
                                    GoogleDriveClient.getOrCreateFolder(
                                        accessToken = token,
                                        name = pendingSubName,
                                        parentId = baseParentId
                                    )
                                } ?: baseParentId
                            } else {
                                baseParentId
                            }
                        } else {
                            val customId = rawFirst.takeIf { it.isNotBlank() && !it.startsWith("PC") }
                                ?: passportDefaultFolderId?.takeIf { it.isNotBlank() }
                            uploadParentId = customId ?: defaultFolderId
                        }
                        builtDrivePath = "My Drive/${customName ?: defaultFolderName}"
                    } else if (!parsedParts.isNullOrEmpty() && parsedParts[0].startsWith("SUBFOLDER:")) {
                        val subSpec = parsedParts[0].removePrefix("SUBFOLDER:")
                        val baseParentId = subSpec.substringBefore(":", defaultFolderId).ifBlank { defaultFolderId }
                        val pendingSubName = subSpec.substringAfter(":", "").trim()
                        uploadParentId = if (pendingSubName.isNotEmpty()) {
                            withSingleAuthRefresh(
                                email = email,
                                initialToken = accessToken,
                                onTokenRefreshed = { accessToken = it }
                            ) { token ->
                                GoogleDriveClient.getOrCreateFolder(
                                    accessToken = token,
                                    name = pendingSubName,
                                    parentId = baseParentId
                                )
                            } ?: baseParentId
                        } else {
                            baseParentId
                        }
                        val customName = parsedParts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: defaultFolderName
                        builtDrivePath = "My Drive/$customName"
                    } else if (!parsedParts.isNullOrEmpty() && parsedParts[0].isNotBlank() && !parsedParts[0].startsWith("PC")) {
                        uploadParentId = parsedParts[0]
                        val customName = parsedParts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: defaultFolderName
                        builtDrivePath = "My Drive/$customName"
                    } else if (targetSubfolder.isNotEmpty()) {
                        val subId = cachedSubfolderId ?: withSingleAuthRefresh(
                            email = email,
                            initialToken = accessToken,
                            onTokenRefreshed = { accessToken = it }
                        ) { token ->
                            GoogleDriveClient.getOrCreateFolder(
                                accessToken = token,
                                name = targetSubfolder,
                                parentId = defaultFolderId
                            )
                        }?.also { cachedSubfolderId = it } ?: defaultFolderId
                        uploadParentId = subId
                        builtDrivePath = "My Drive/$defaultFolderName/$targetSubfolder"
                    } else {
                        uploadParentId = defaultFolderId
                        builtDrivePath = "My Drive/$defaultFolderName"
                    }

                    val uploaded = withSingleAuthRefresh(
                        email = email,
                        initialToken = accessToken,
                        onTokenRefreshed = { accessToken = it }
                    ) { token ->
                        GoogleDriveClient.uploadFile(
                            accessToken = token,
                            file = file,
                            mimeType = mimeType,
                            fileName = doc.fileName,
                            parentId = uploadParentId
                        )
                    }

                    if (uploaded) {
                        if (isPassportDoc) {
                            pendingPassportPrefs.edit().remove(doc.fileName).apply()
                        }
                        pendingUploadPrefs.edit().remove(doc.fileName).apply()
                        database.documentDao().updateDocument(
                            doc.copy(
                                isUploaded = true,
                                drivePath = builtDrivePath,
                                timestamp = System.currentTimeMillis()
                            )
                        )
                        syncedCount++
                    } else {
                        hasTransientFailures = true
                    }
                } catch (_: UserRecoverableAuthException) {
                    if (syncedCount > 0) {
                        showBackgroundSyncSuccessNotification(syncedCount)
                    }
                    return@withContext Result.failure()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    android.util.Log.w("DriveAutoSyncWorker", "Background upload failed for ${doc.fileName}: ${e.message}")
                    hasTransientFailures = true
                } finally {
                    DriveSyncCoordination.inFlightDocIds.remove(doc.id)
                }
            }

            if (syncedCount > 0) {
                showBackgroundSyncSuccessNotification(syncedCount)
            }

            if (hasTransientFailures) Result.retry() else Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            android.util.Log.e("DriveAutoSyncWorker", "Unexpected worker error: ${e.message}", e)
            Result.retry()
        } finally {
            DriveSyncCoordination.isWorkerRunning.set(false)
        }
    }

    @Suppress("DEPRECATION")
    private fun fetchDriveToken(email: String): String {
        val scope = "oauth2:https://www.googleapis.com/auth/drive"
        return GoogleAuthUtil.getToken(applicationContext, email, scope)
    }

    private suspend fun <T> withSingleAuthRefresh(
        email: String,
        initialToken: String,
        onTokenRefreshed: (String) -> Unit,
        block: suspend (String) -> T
    ): T {
        return try {
            block(initialToken)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val isAuthError = e.message?.contains("401") == true ||
                e.message?.contains("403") == true ||
                e.message?.contains("Unauthorized", ignoreCase = true) == true
            if (isAuthError) {
                try {
                    GoogleAuthUtil.clearToken(applicationContext, initialToken)
                } catch (_: Exception) {}
                val refreshed = fetchDriveToken(email)
                onTokenRefreshed(refreshed)
                block(refreshed)
            } else {
                throw e
            }
        }
    }

    private fun resolveLocalFileForRetry(doc: DocumentEntity): File? {
        val direct = File(doc.localFilePath)
        if (direct.exists() && direct.length() > 0L) return direct
        val fallback = File(applicationContext.filesDir, doc.fileName)
        if (fallback.exists() && fallback.length() > 0L) return fallback
        val baseName = doc.fileName.substringBeforeLast(".")
        for (ext in listOf("pdf", "webp", "jpeg", "jpg")) {
            val candidate = File(applicationContext.filesDir, "$baseName.$ext")
            if (candidate.exists() && candidate.length() > 0L) return candidate
        }
        return null
    }

    private fun showBackgroundSyncSuccessNotification(syncedCount: Int, isLocalPc: Boolean = false) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    applicationContext,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }

            val channelId = "drive_background_sync_channel"
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "Background Sync",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifies when pending scans finish uploading automatically in the background"
                }
                nm.createNotificationChannel(channel)
            }

            val intent = Intent(applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                applicationContext,
                4021,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val label = if (syncedCount == 1) "1 pending document" else "$syncedCount pending documents"
            val title = if (isLocalPc) "PC Local Drive Sync Complete" else "Google Drive Sync Complete"
            val body = if (isLocalPc) {
                "Sent $label directly to your PC over Wi-Fi."
            } else {
                "Uploaded $label automatically in the background."
            }
            val notification = NotificationCompat.Builder(applicationContext, channelId)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()

            nm.notify(4021, notification)
        } catch (_: Exception) {}
    }
}
