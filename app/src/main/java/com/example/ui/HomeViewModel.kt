package com.example.ui

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.storage.FirebaseStorage
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.AppDatabase
import com.example.data.CompressionPresetSpec
import com.example.data.DocumentEntity
import com.example.data.ImageProcessor
import com.example.data.DiscoveredPcServer
import com.example.data.LocalDocumentOcrParser
import com.example.data.LocalOcrRunner
import com.example.data.LocalPcSecureStorage
import com.example.data.LocalPcServerConfig
import com.example.data.LocalPcServerSpec
import com.example.data.MultiPageLayoutMode
import com.example.data.MultiPageLayoutSpec
import com.example.data.PcDriveVolume
import com.example.data.PcServerHealth
import com.example.data.PortalDocumentPreset
import com.example.data.PortalPresetMutationResult
import com.example.data.PortalPresetSpec
import com.example.data.PortalProfile
import com.example.data.PortalRuleFormat
import com.example.data.PresetMutationResult
import com.example.data.PresetMutationStatus
import com.example.data.SettingsRepository
import com.example.data.StorageBackendMode
import com.example.network.Content
import com.example.network.DocumentAnalysisResult
import com.example.network.GeminiRetrofitClient
import com.example.network.GenerateContentRequest
import com.example.network.GenerationConfig
import com.example.network.InlineData
import com.example.network.LocalPcDiscoveryManager
import com.example.network.LocalPcDriveClient
import com.example.network.Part
import com.example.network.GoogleDriveClient
import com.example.network.GoogleDriveFolder
import com.example.worker.DriveAutoSyncScheduler
import com.example.worker.DriveSyncCoordination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.sync.withLock
import android.util.Log

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.MainActivity

enum class UploadFormat {
    JPEG,
    PDF,
    BOTH
}

enum class QueueItemPhase {
    PROCESSING,
    AWAITING_CONFIRMATION,
    COMPLETED,
    SAVED_LOCALLY_NEEDS_SYNC,
    FAILED,
    CANCELLED;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == SAVED_LOCALLY_NEEDS_SYNC || this == FAILED || this == CANCELLED
}

enum class StatusBannerTone {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

sealed interface StatusBannerState {
    data object Hidden : StatusBannerState
    data class Processing(val message: String) : StatusBannerState
    data class Visible(
        val message: String,
        val tone: StatusBannerTone
    ) : StatusBannerState
}

sealed interface AutoRetrySyncState {
    data object Idle : AutoRetrySyncState
    data class WaitingForNetwork(val pendingCount: Int) : AutoRetrySyncState
    data class Scheduled(
        val pendingCount: Int,
        val attempt: Int,
        val nextRetryDelaySec: Int
    ) : AutoRetrySyncState
    data class RetryingNow(
        val pendingCount: Int,
        val activeLabel: String
    ) : AutoRetrySyncState
}

sealed interface FolderBrowserAsyncState {
    data object Idle : FolderBrowserAsyncState
    data object Loading : FolderBrowserAsyncState
    data object Loaded : FolderBrowserAsyncState
    data class DiagnosticNotice(val message: String, val isSuccess: Boolean) : FolderBrowserAsyncState
    data class Error(val message: String) : FolderBrowserAsyncState
}

data class DriveFolderBrowserState(
    val pathStack: List<GoogleDriveFolder> = listOf(GoogleDriveFolder("root", "My Drive")),
    val subfolders: List<GoogleDriveFolder> = emptyList(),
    val asyncState: FolderBrowserAsyncState = FolderBrowserAsyncState.Idle
) {
    val currentFolder: GoogleDriveFolder
        get() = pathStack.lastOrNull() ?: GoogleDriveFolder("root", "My Drive")
    val currentFolderId: String
        get() = currentFolder.id
    val currentFolderName: String
        get() = currentFolder.name
    val isLoading: Boolean
        get() = asyncState is FolderBrowserAsyncState.Loading
    val errorMessage: String?
        get() = (asyncState as? FolderBrowserAsyncState.Error)?.message
    val diagnosticNotice: FolderBrowserAsyncState.DiagnosticNotice?
        get() = asyncState as? FolderBrowserAsyncState.DiagnosticNotice
}

sealed interface DriveFilesUiState {
    data object Idle : DriveFilesUiState
    data class Loading(val cachedFiles: List<com.example.network.DriveFile> = emptyList()) : DriveFilesUiState
    data class Success(val files: List<com.example.network.DriveFile>) : DriveFilesUiState
    data class Error(
        val message: String,
        val cachedFiles: List<com.example.network.DriveFile> = emptyList()
    ) : DriveFilesUiState

    val currentFiles: List<com.example.network.DriveFile>
        get() = when (this) {
            Idle -> emptyList()
            is Loading -> cachedFiles
            is Success -> files
            is Error -> cachedFiles
        }
    val isLoading: Boolean
        get() = this is Loading
    val errorMessage: String?
        get() = (this as? Error)?.message
}

sealed interface PcConnectionUiState {
    data object Idle : PcConnectionUiState
    data object Scanning : PcConnectionUiState
    data object Pairing : PcConnectionUiState
    data object Testing : PcConnectionUiState
    data class Connected(val health: PcServerHealth) : PcConnectionUiState
    data class Error(val message: String) : PcConnectionUiState
}

data class PendingDocument(
    val queueId: String,
    val compressedFile: File,
    val initialPersonName: String,
    val initialDocumentType: String,
    val pageFiles: List<File>? = null,
    val initialFormat: UploadFormat = UploadFormat.PDF,
    val layoutMode: MultiPageLayoutMode = MultiPageLayoutMode.AUTO,
    val isAutoA4IdSheet: Boolean = false,
    val previewTargetSizeKb: Int = 0,
    val previewCodec: String = ""
)

data class BatchGroup(
    val id: String = java.util.UUID.randomUUID().toString(),
    val uris: List<Uri>,
    val isIdCard: Boolean
)

enum class AuthState {
    LOADING,
    NOT_LOGGED_IN,
    DEVICE_MISMATCH,
    PENDING_APPROVAL,
    APPROVED,
    EXPIRED
}

data class AppUser(
    val email: String = "",
    val deviceId: String = "",
    val deviceModel: String = "",
    val isApproved: Boolean = false,
    val isAdmin: Boolean = false,
    val role: String = "user",
    val status: String = "pending",
    val currentSessionToken: String = "",
    val expiryTimestamp: Long = 0L,
    val registrationTimestamp: Long = 0L,
    val lastActiveTimestamp: Long = 0L,
    val totalScannedCount: Long = 0L
)

class HomeViewModel(
    private val database: AppDatabase,
    private val settingsRepository: SettingsRepository,
    private val context: Context
) : ViewModel() {

    private val _batchVerificationGroups = MutableStateFlow<List<BatchGroup>?>(null)
    val batchVerificationGroups: StateFlow<List<BatchGroup>?> = _batchVerificationGroups.asStateFlow()

    override fun onCleared() {
        super.onCleared()
        synchronized(autoRetryLock) {
            autoRetryJob?.cancel()
        }
        unregisterNetworkRecoveryCallback()
        cleanupShrinkPdfTempFile()
        authListenerRegistration?.remove()
        usersListenerRegistration?.remove()
    }


    val documents = database.documentDao().getAllDocuments()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val targetSizeKb = settingsRepository.targetSizeKb
        .stateIn(viewModelScope, SharingStarted.Lazily, 500)

    val customSizePresetsKb: StateFlow<List<Int>> = settingsRepository.customSizePresetsKb
        .stateIn(viewModelScope, SharingStarted.Eagerly, CompressionPresetSpec.DEFAULT_PRESETS_KB)

    val recentTargetSizesKb: StateFlow<List<Int>> = settingsRepository.recentTargetSizesKb
        .stateIn(viewModelScope, SharingStarted.Eagerly, listOf(500))

    val portalProfiles: StateFlow<List<PortalProfile>> = settingsRepository.portalProfiles
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val activePortalId: StateFlow<String?> = settingsRepository.activePortalId
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val activePortalRuleId: StateFlow<String?> = settingsRepository.activePortalRuleId
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val imageFormatWriteSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private val _imageFormatOverride = MutableStateFlow<String?>(null)

    val imageFormat: StateFlow<String> = combine(
        settingsRepository.imageFormat,
        _imageFormatOverride
    ) { stored, override ->
        (override ?: stored).trim().uppercase()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, "PDF")

    private val preferredLayoutWriteSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private val _preferredLayoutOverride = MutableStateFlow<MultiPageLayoutMode?>(null)

    val preferredMultiPageLayout: StateFlow<MultiPageLayoutMode> = combine(
        settingsRepository.preferredMultiPageLayout,
        _preferredLayoutOverride
    ) { stored, override ->
        override ?: stored
    }.stateIn(viewModelScope, SharingStarted.Eagerly, MultiPageLayoutMode.AUTO)

    val compressionCodec = settingsRepository.compressionCodec
        .stateIn(viewModelScope, SharingStarted.Lazily, "WEBP")

    val autoEnhanceEnabled = settingsRepository.autoEnhanceEnabled
        .stateIn(viewModelScope, SharingStarted.Lazily, true)

    val passportTargetSizeKb = settingsRepository.passportTargetSizeKb
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val storageBackendMode: StateFlow<StorageBackendMode> = settingsRepository.storageBackendMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, StorageBackendMode.GOOGLE_DRIVE)

    val localPcConfig: StateFlow<LocalPcServerConfig> = settingsRepository.localPcConfig
        .stateIn(viewModelScope, SharingStarted.Eagerly, LocalPcServerConfig())

    private val _discoveredPcServers = MutableStateFlow<List<DiscoveredPcServer>>(emptyList())
    val discoveredPcServers: StateFlow<List<DiscoveredPcServer>> = _discoveredPcServers.asStateFlow()

    private val _isScanningPcServers = MutableStateFlow(false)
    val isScanningPcServers: StateFlow<Boolean> = _isScanningPcServers.asStateFlow()

    private val _pcConnectionUiState = MutableStateFlow<PcConnectionUiState>(PcConnectionUiState.Idle)
    val pcConnectionUiState: StateFlow<PcConnectionUiState> = _pcConnectionUiState.asStateFlow()

    private val _pcDrives = MutableStateFlow<List<PcDriveVolume>>(emptyList())
    val pcDrives: StateFlow<List<PcDriveVolume>> = _pcDrives.asStateFlow()

    private val _isLoadingPcDrives = MutableStateFlow(false)
    val isLoadingPcDrives: StateFlow<Boolean> = _isLoadingPcDrives.asStateFlow()

    private val _isSwitchingPcDrive = MutableStateFlow(false)
    val isSwitchingPcDrive: StateFlow<Boolean> = _isSwitchingPcDrive.asStateFlow()

    private val _isOpeningRemoteFile = MutableStateFlow(false)
    val isOpeningRemoteFile: StateFlow<Boolean> = _isOpeningRemoteFile.asStateFlow()

    val passportDriveFolderId: StateFlow<String?> = combine(
        settingsRepository.storageBackendMode,
        settingsRepository.passportDriveFolderId,
        settingsRepository.pcPassportFolderId
    ) { mode, driveId, pcId ->
        if (mode == StorageBackendMode.LOCAL_PC) pcId else driveId
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val passportDriveFolderName: StateFlow<String?> = combine(
        settingsRepository.storageBackendMode,
        settingsRepository.passportDriveFolderName,
        settingsRepository.pcPassportFolderName
    ) { mode, driveName, pcName ->
        if (mode == StorageBackendMode.LOCAL_PC) pcName else driveName
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val printDriveFolderId: StateFlow<String?> = combine(
        settingsRepository.storageBackendMode,
        settingsRepository.printDriveFolderId,
        settingsRepository.pcPrintFolderId
    ) { mode, driveId, pcId ->
        if (mode == StorageBackendMode.LOCAL_PC) pcId else driveId
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val printDriveFolderName: StateFlow<String?> = combine(
        settingsRepository.storageBackendMode,
        settingsRepository.printDriveFolderName,
        settingsRepository.pcPrintFolderName
    ) { mode, driveName, pcName ->
        if (mode == StorageBackendMode.LOCAL_PC) pcName else driveName
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val ADMIN_SECURITY_KEY = "DASMO_ADMIN_SEC_26042004_SUBHOJIT_CYBER_KEY"
    private val firestore = FirebaseFirestore.getInstance()
    private var authListenerRegistration: ListenerRegistration? = null
    private var usersListenerRegistration: ListenerRegistration? = null
    private var currentSessionToken: String? = null
    // BUG FIX: track the auth listening job to prevent duplicate collectors if called multiple times
    private var authListeningJob: kotlinx.coroutines.Job? = null

    private val _authState = MutableStateFlow(AuthState.LOADING)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private val _isAdmin = MutableStateFlow(false)
    val isAdmin: StateFlow<Boolean> = _isAdmin.asStateFlow()

    private val _allUsers = MutableStateFlow<List<AppUser>>(emptyList())
    val allUsers: StateFlow<List<AppUser>> = _allUsers.asStateFlow()

    private val _dbLogs = MutableStateFlow<List<String>>(emptyList())
    val dbLogs: StateFlow<List<String>> = _dbLogs.asStateFlow()

    fun addDbLog(msg: String) {
        android.util.Log.d("DB_LOG", msg)
        val time = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
        _dbLogs.value = _dbLogs.value + "[$time] $msg"
    }

    fun clearDbLogs() {
        _dbLogs.value = emptyList()
    }

    fun loginUser(email: String, deviceId: String) {
        val normalizedEmail = email.trim().lowercase()
        addDbLog("loginUser called for: $normalizedEmail")
        _authState.value = AuthState.LOADING
        viewModelScope.launch {
            settingsRepository.setGoogleEmail(normalizedEmail)
            observeUserDoc(normalizedEmail, deviceId)
            autoRetryAttemptCount.set(0)
            scheduleAutoRetryPendingUploads(reason = "google_login", immediate = true)
        }
    }

    fun startAuthListening(deviceId: String) {
        val currentModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        addDbLog("startAuthListening: deviceId=$deviceId, Model=$currentModel")
        // BUG FIX: cancel previous auth listening job to avoid stacking up duplicate collectors
        authListeningJob?.cancel()
        authListeningJob = viewModelScope.launch {
            googleEmail.collect { email ->
                if (email.isNullOrEmpty()) {
                    addDbLog("No user signed in. State -> NOT_LOGGED_IN")
                    authListenerRegistration?.remove()
                    authListenerRegistration = null
                    usersListenerRegistration?.remove()
                    usersListenerRegistration = null
                    _authState.value = AuthState.NOT_LOGGED_IN
                    _isAdmin.value = false
                } else {
                    observeUserDoc(email, deviceId)
                }
            }
        }
    }

    private fun observeUserDoc(email: String, deviceId: String) {
        val currentModel = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        val normalizedEmail = email.trim().lowercase()
        val isAdminEmail = normalizedEmail == "subhojitpaul26042004@gmail.com"
        val safeDeviceId = if (deviceId.isNullOrBlank()) "unknown_device" else deviceId

        if (_authState.value == AuthState.NOT_LOGGED_IN) {
            _authState.value = AuthState.LOADING
        }

        authListenerRegistration?.remove()

        if (currentSessionToken == null) {
            currentSessionToken = java.util.UUID.randomUUID().toString()
        }
        val activeSessionToken = currentSessionToken ?: java.util.UUID.randomUUID().toString().also { currentSessionToken = it }
        val docRef = firestore.collection("dasmo_scanner_users").document(normalizedEmail)

        addDbLog("Observing Firestore user doc: users/$normalizedEmail (isAdmin=$isAdminEmail)")

        authListenerRegistration = docRef.addSnapshotListener { snapshot, e ->
            if (e != null) {
                addDbLog("Firestore snapshot error for users/$normalizedEmail: ${e.message}")
                return@addSnapshotListener
            }
            if (snapshot != null && snapshot.exists()) {
                val rawApproved = snapshot.getBoolean("isApproved") ?: snapshot.getBoolean("dasmo_isApproved") ?: false
                val rawStatus = snapshot.getString("status") ?: snapshot.getString("dasmo_status") ?: "pending"
                val rawRole = snapshot.getString("role") ?: snapshot.getString("dasmo_role") ?: if (isAdminEmail) "admin" else "user"
                val rawDeviceId = snapshot.getString("deviceId") ?: snapshot.getString("dasmo_deviceId") ?: ""
                val rawDeviceModel = snapshot.getString("deviceModel") ?: ""
                val rawExpiry = snapshot.getLong("expiryTimestamp") ?: 0L
                val rawAdmin = isAdminEmail || rawRole == "admin" || (snapshot.getBoolean("isAdmin") ?: false) || (snapshot.getBoolean("dasmo_isAdmin") ?: false)

                val isApproved = rawApproved || rawStatus == "approved" || rawAdmin

                // 1. Strict Hardware Device Binding Check (One Account Per Physical Device)
                if (rawDeviceId.isNotEmpty() && rawDeviceId != safeDeviceId) {
                    addDbLog("DEVICE MISMATCH: Account bound to '$rawDeviceModel' ($rawDeviceId). Current device is '$currentModel' ($safeDeviceId)")
                    _authState.value = AuthState.DEVICE_MISMATCH
                    _isAdmin.value = false
                    return@addSnapshotListener
                }

                // If not yet bound to a device (first login or after admin unbinds), bind this physical device ONCE:
                if (rawDeviceId.isEmpty()) {
                    docRef.update(
                        mapOf(
                            "deviceId" to safeDeviceId,
                            "dasmo_deviceId" to safeDeviceId,
                            "deviceModel" to currentModel
                        )
                    )
                }

                if (rawAdmin) {
                    addDbLog("Admin authenticated: $normalizedEmail on bound device. State -> APPROVED")
                    _authState.value = AuthState.APPROVED
                    _isAdmin.value = true
                    if (usersListenerRegistration == null) {
                        listenToAllUsers()
                    }
                } else {
                    _isAdmin.value = false

                    // 2. Admin Approval Verification
                    if (!isApproved || rawStatus != "approved") {
                        addDbLog("AWAITING APPROVAL: User $normalizedEmail status is '$rawStatus' (isApproved=$isApproved). Access blocked.")
                        _authState.value = AuthState.PENDING_APPROVAL
                        return@addSnapshotListener
                    }

                    // 3. Expiration Check
                    if (rawExpiry > 0L && System.currentTimeMillis() > rawExpiry) {
                        addDbLog("PLAN EXPIRED: Subscription ended for $normalizedEmail.")
                        _authState.value = AuthState.EXPIRED
                        return@addSnapshotListener
                    }

                    // 4. Approved & Device Matched: Full Access!
                    addDbLog("ACCESS GRANTED: User $normalizedEmail approved on bound device ($safeDeviceId).")
                    _authState.value = AuthState.APPROVED
                }
            } else {
                // User not registered in Firestore -> Create record ONCE
                addDbLog("Registering new user record in Firestore: users/$normalizedEmail")
                val userDoc = mapOf(
                    "email" to normalizedEmail,
                    "deviceId" to safeDeviceId,
                    "dasmo_deviceId" to safeDeviceId,
                    "deviceModel" to currentModel,
                    "currentSessionToken" to activeSessionToken,
                    "expiryTimestamp" to 0L,
                    "registrationTimestamp" to System.currentTimeMillis(),
                    "lastActiveTimestamp" to System.currentTimeMillis(),
                    "totalScannedCount" to 0L,
                    "isApproved" to isAdminEmail,
                    "dasmo_isApproved" to isAdminEmail,
                    "isAdmin" to isAdminEmail,
                    "dasmo_isAdmin" to isAdminEmail,
                    "role" to if (isAdminEmail) "admin" else "user",
                    "dasmo_role" to if (isAdminEmail) "admin" else "user",
                    "status" to if (isAdminEmail) "approved" else "pending",
                    "dasmo_status" to if (isAdminEmail) "approved" else "pending",
                    "appTag" to "dasmo_scanner"
                )
                docRef.set(userDoc, com.google.firebase.firestore.SetOptions.merge()).addOnSuccessListener {
                    addDbLog("Registered record for $normalizedEmail.")
                }.addOnFailureListener { e ->
                    Log.e("HomeViewModel", "Failed to register record for $normalizedEmail", e)
                    addDbLog("Error registering user record: ${e.localizedMessage}")
                    postStatusMessage("Registration sync warning: ${e.localizedMessage}", StatusBannerTone.WARNING)
                }

                if (isAdminEmail) {
                    _authState.value = AuthState.APPROVED
                    _isAdmin.value = true
                    if (usersListenerRegistration == null) {
                        listenToAllUsers()
                    }
                } else {
                    _authState.value = AuthState.PENDING_APPROVAL
                    _isAdmin.value = false
                }
            }
        }
    }


    private fun listenToAllUsers() {
        usersListenerRegistration?.remove()
        addDbLog("listenToAllUsers: Subscribing to snapshots for 'users' collection in Firestore.")
        usersListenerRegistration = firestore.collection("dasmo_scanner_users").addSnapshotListener { snapshot, e ->
            if (e != null) {
                addDbLog("listenToAllUsers ERROR: ${e.message}")
                postStatusMessage("Error loading users: ${e.message}", StatusBannerTone.ERROR)
                return@addSnapshotListener
            }
            if (snapshot != null) {
                addDbLog("listenToAllUsers: Received collection snapshot. Total documents = ${snapshot.size()}")
                val oldPendingEmails = _allUsers.value
                    .filter { it.status == "pending" || (!it.isApproved && !it.isAdmin) }
                    .map { it.email.trim().lowercase() }
                    .toSet()

                val users = snapshot.documents.mapNotNull { doc ->
                    val email = doc.getString("email")?.takeIf { it.isNotBlank() } ?: doc.id
                    val isSuperAdmin = email.trim().lowercase() == "subhojitpaul26042004@gmail.com"
                    val isApprovedVal = doc.getBoolean("dasmo_isApproved") ?: doc.getBoolean("isApproved") ?: false
                    val statusVal = doc.getString("dasmo_status") ?: doc.getString("status") ?: "pending"
                    val roleVal = doc.getString("dasmo_role") ?: doc.getString("role") ?: if (isSuperAdmin) "admin" else "user"
                    val deviceIdVal = doc.getString("dasmo_deviceId") ?: doc.getString("deviceId") ?: ""
                    val deviceModelVal = doc.getString("deviceModel") ?: ""
                    val sessionVal = doc.getString("currentSessionToken") ?: ""
                    val expiryVal = doc.getLong("expiryTimestamp") ?: 0L
                    val regVal = doc.getLong("registrationTimestamp") ?: 0L
                    val lastActiveVal = doc.getLong("lastActiveTimestamp") ?: 0L
                    val totalScansVal = doc.getLong("totalScannedCount") ?: doc.getLong("scannedCount") ?: doc.getLong("scanCount") ?: 0L
                    val isAdminVal = isSuperAdmin || roleVal == "admin" || (doc.getBoolean("isAdmin") ?: false) || (doc.getBoolean("dasmo_isAdmin") ?: false)

                    AppUser(
                        email = email,
                        deviceId = deviceIdVal,
                        deviceModel = deviceModelVal,
                        isApproved = isApprovedVal || statusVal == "approved" || isAdminVal,
                        isAdmin = isAdminVal,
                        role = if (isAdminVal) "admin" else roleVal,
                        status = if (isAdminVal) "approved" else statusVal,
                        currentSessionToken = sessionVal,
                        expiryTimestamp = expiryVal,
                        registrationTimestamp = regVal,
                        lastActiveTimestamp = lastActiveVal,
                        totalScannedCount = totalScansVal
                    )
                }

                if (_allUsers.value.isNotEmpty()) {
                    val currentPending = users.filter { it.status == "pending" && !it.isAdmin }
                    for (u in currentPending) {
                        val normEmail = u.email.trim().lowercase()
                        if (!oldPendingEmails.contains(normEmail) && normEmail != "subhojitpaul26042004@gmail.com") {
                            addDbLog("listenToAllUsers: NEW PENDING ACCESS REQUEST: ${u.email}")
                            _newRequestNotification.value = u.email
                            sendSystemNotification(u.email)
                        }
                    }
                }

                _allUsers.value = users
            }
        }
    }

    fun toggleUserApproval(email: String, currentStatus: Boolean) {
        val currentLoggedInEmail = googleEmail.value?.trim()?.lowercase() ?: ""
        if (currentLoggedInEmail != "subhojitpaul26042004@gmail.com") {
            postStatusMessage("Unauthorized action!", StatusBannerTone.ERROR)
            return
        }
        val newApproved = !currentStatus
        val newStatus = if (newApproved) "approved" else "rejected"
        firestore.collection("dasmo_scanner_users").document(email.trim().lowercase()).update(
            "isApproved", newApproved,
            "dasmo_isApproved", newApproved,
            "status", newStatus,
            "dasmo_status", newStatus,
            "adminKey", ADMIN_SECURITY_KEY
        )
    }

    fun approveUser(email: String) {
        val currentLoggedInEmail = googleEmail.value?.trim()?.lowercase() ?: ""
        if (currentLoggedInEmail != "subhojitpaul26042004@gmail.com") {
            postStatusMessage("Unauthorized action!", StatusBannerTone.ERROR)
            return
        }
        firestore.collection("dasmo_scanner_users").document(email.trim().lowercase()).update(
            "isApproved", true,
            "dasmo_isApproved", true,
            "status", "approved",
            "dasmo_status", "approved",
            "adminKey", ADMIN_SECURITY_KEY
        ).addOnSuccessListener {
            postStatusMessage("User $email approved successfully!", StatusBannerTone.SUCCESS)
        }.addOnFailureListener { e ->
            postStatusMessage("Failed to approve $email: ${e.localizedMessage}", StatusBannerTone.ERROR)
        }
    }

    fun declineUser(email: String) {
        val currentLoggedInEmail = googleEmail.value?.trim()?.lowercase() ?: ""
        if (currentLoggedInEmail != "subhojitpaul26042004@gmail.com") {
            postStatusMessage("Unauthorized action!", StatusBannerTone.ERROR)
            return
        }
        firestore.collection("dasmo_scanner_users").document(email.trim().lowercase()).update(
            "isApproved", false,
            "dasmo_isApproved", false,
            "status", "rejected",
            "dasmo_status", "rejected",
            "adminKey", ADMIN_SECURITY_KEY
        ).addOnSuccessListener {
            postStatusMessage("User $email access revoked.", StatusBannerTone.WARNING)
        }
    }

    /**
     * Unbinds the user's hardware device so they can register a new phone upon approval.
     */
    fun revokeUserDevice(email: String) {
        val currentLoggedInEmail = googleEmail.value?.trim()?.lowercase() ?: ""
        if (currentLoggedInEmail != "subhojitpaul26042004@gmail.com") {
            postStatusMessage("Unauthorized action!", StatusBannerTone.ERROR)
            return
        }
        firestore.collection("dasmo_scanner_users").document(email.trim().lowercase()).update(
            mapOf(
                "deviceId" to "",
                "dasmo_deviceId" to "",
                "deviceModel" to "",
                "isApproved" to false,
                "dasmo_isApproved" to false,
                "status" to "pending",
                "dasmo_status" to "pending",
                "currentSessionToken" to "",
                "adminKey" to ADMIN_SECURITY_KEY
            )
        ).addOnSuccessListener {
            postStatusMessage("Device lock reset for $email. User can now bind a new device.", StatusBannerTone.SUCCESS)
        }
    }

    fun updateUserExpiry(email: String, expiryTimestamp: Long) {
        val currentLoggedInEmail = googleEmail.value?.trim()?.lowercase() ?: ""
        if (currentLoggedInEmail != "subhojitpaul26042004@gmail.com") {
            postStatusMessage("Unauthorized action!", StatusBannerTone.ERROR)
            return
        }
        firestore.collection("dasmo_scanner_users").document(email.trim().lowercase()).update(
            mapOf(
                "expiryTimestamp" to expiryTimestamp,
                "adminKey" to ADMIN_SECURITY_KEY
            )
        ).addOnSuccessListener {
            postStatusMessage("Updated access plan duration for $email.", StatusBannerTone.SUCCESS)
        }
    }

    fun deleteUser(email: String) {
        val currentLoggedInEmail = googleEmail.value?.trim()?.lowercase() ?: ""
        if (currentLoggedInEmail != "subhojitpaul26042004@gmail.com") {
            postStatusMessage("Unauthorized action!", StatusBannerTone.ERROR)
            return
        }
        val docRef = firestore.collection("dasmo_scanner_users").document(email.trim().lowercase())
        docRef.update("status", "deleted", "adminKey", ADMIN_SECURITY_KEY)
            .addOnCompleteListener {
                docRef.delete().addOnSuccessListener {
                    postStatusMessage("Deleted user $email from database.", StatusBannerTone.WARNING)
                }
            }
    }

    fun createUserManually(email: String, role: String, status: String, expiryTimestamp: Long = 0L) {
        val currentLoggedInEmail = googleEmail.value?.trim()?.lowercase() ?: ""
        if (currentLoggedInEmail != "subhojitpaul26042004@gmail.com") {
            postStatusMessage("Unauthorized action!", StatusBannerTone.ERROR)
            return
        }
        val trimmed = email.trim().lowercase()
        val isApproved = status == "approved"
        val isAdmin = role == "admin"
        val doc = mapOf(
            "email" to trimmed,
            "role" to role,
            "dasmo_role" to role,
            "status" to status,
            "dasmo_status" to status,
            "isApproved" to isApproved,
            "dasmo_isApproved" to isApproved,
            "isAdmin" to isAdmin,
            "dasmo_isAdmin" to isAdmin,
            "expiryTimestamp" to expiryTimestamp,
            "registrationTimestamp" to System.currentTimeMillis(),
            "lastActiveTimestamp" to System.currentTimeMillis(),
            "totalScannedCount" to 0L,
            "appTag" to "admin_preapproved",
            "adminKey" to ADMIN_SECURITY_KEY
        )
        firestore.collection("dasmo_scanner_users").document(trimmed).set(doc, com.google.firebase.firestore.SetOptions.merge())
            .addOnSuccessListener {
                postStatusMessage("Created and pre-approved account for $trimmed.", StatusBannerTone.SUCCESS)
            }
    }

    fun incrementUserScannedCount() {
        val email = googleEmail.value?.trim()?.lowercase() ?: return
        if (email.isEmpty()) return
        firestore.collection("dasmo_scanner_users").document(email).update(
            "totalScannedCount", com.google.firebase.firestore.FieldValue.increment(1),
            "lastActiveTimestamp", System.currentTimeMillis()
        ).addOnFailureListener { err ->
            addDbLog("Failed to increment user scan count: ${err.message}")
        }
    }

    private fun sendSystemNotification(email: String) {
        try {
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channelId = "admin_notifications"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "Admin Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Alerts for new user access requests"
                    enableLights(true)
                    enableVibration(true)
                }
                notificationManager.createNotificationChannel(channel)
            }

            val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            val pendingIntent = if (intent != null) {
                PendingIntent.getActivity(
                    context,
                    0,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                null
            }

            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Access Requested")
                .setContentText("User $email is requesting access.")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            notificationManager.notify(email.hashCode(), notification)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    val useA4Format = settingsRepository.useA4Format
        .stateIn(viewModelScope, SharingStarted.Lazily, true)

    val enableAiAnalysis = settingsRepository.enableAiAnalysis
        .stateIn(viewModelScope, SharingStarted.Lazily, true)

    val showConfirmation = settingsRepository.showConfirmation
        .stateIn(viewModelScope, SharingStarted.Lazily, true)

    val storageLimitMb = settingsRepository.storageLimitMb
        .stateIn(viewModelScope, SharingStarted.Lazily, 100)

    val batchPagesPerDoc = settingsRepository.batchPagesPerDoc
        .stateIn(viewModelScope, SharingStarted.Lazily, 2)

    val googleEmail = settingsRepository.googleEmail
        .stateIn(viewModelScope, SharingStarted.Lazily, null)

    val googleDriveFolderId = settingsRepository.driveFolderId
        .stateIn(viewModelScope, SharingStarted.Eagerly, "root")

    val googleDriveFolderName = settingsRepository.driveFolderName
        .stateIn(viewModelScope, SharingStarted.Eagerly, "My Drive")

    val pcFolderId = settingsRepository.pcFolderId
        .stateIn(viewModelScope, SharingStarted.Eagerly, LocalPcServerSpec.ROOT_FOLDER_ID)

    val pcFolderName = settingsRepository.pcFolderName
        .stateIn(viewModelScope, SharingStarted.Eagerly, "PC Root")

    val driveFolderId: StateFlow<String> = combine(
        settingsRepository.storageBackendMode,
        settingsRepository.driveFolderId,
        settingsRepository.pcFolderId
    ) { mode, gId, pId ->
        if (mode == StorageBackendMode.LOCAL_PC) pId else gId
    }.stateIn(viewModelScope, SharingStarted.Eagerly, "root")

    val driveFolderName: StateFlow<String> = combine(
        settingsRepository.storageBackendMode,
        settingsRepository.driveFolderName,
        settingsRepository.pcFolderName
    ) { mode, gName, pName ->
        if (mode == StorageBackendMode.LOCAL_PC) pName else gName
    }.stateIn(viewModelScope, SharingStarted.Eagerly, "My Drive")

    val isLocalPcReady: StateFlow<Boolean> = settingsRepository.localPcConfig
        .map { cfg -> cfg.isConfiguredAndPaired && LocalPcSecureStorage.loadCredentials(context) != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val isActiveDestinationReady: StateFlow<Boolean> = combine(
        settingsRepository.storageBackendMode,
        settingsRepository.googleEmail,
        isLocalPcReady
    ) { mode, email, pcReady ->
        when (mode) {
            StorageBackendMode.LOCAL_PC -> pcReady
            StorageBackendMode.GOOGLE_DRIVE -> !email.isNullOrBlank()
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _targetSubfolder = MutableStateFlow("")
    val targetSubfolder = _targetSubfolder.asStateFlow()

    private val _publicFolderSize = MutableStateFlow<Long>(0L)
    val publicFolderSize = _publicFolderSize.asStateFlow()

    fun updatePublicFolderSize() {
        viewModelScope.launch(Dispatchers.IO) {
            val size = ImageProcessor.getPublicFolderSize(context)
            _publicFolderSize.value = size
        }
    }

    private val _subfolderAtLastSizeChange = MutableStateFlow<String?>(null)
    val subfolderAtLastSizeChange = _subfolderAtLastSizeChange.asStateFlow()

    fun setSubfolderAtLastSizeChange(value: String?) {
        _subfolderAtLastSizeChange.value = value
    }

    private val _autoRetrySyncState = MutableStateFlow<AutoRetrySyncState>(AutoRetrySyncState.Idle)
    val autoRetrySyncState: StateFlow<AutoRetrySyncState> = _autoRetrySyncState.asStateFlow()

    private val inFlightDocIds = DriveSyncCoordination.inFlightDocIds
    private val isAutoRetrySweeping = java.util.concurrent.atomic.AtomicBoolean(false)
    private val pendingResweepRequested = java.util.concurrent.atomic.AtomicBoolean(false)
    private val autoRetryLock = Any()
    private var autoRetryJob: kotlinx.coroutines.Job? = null
    private val autoRetryAttemptCount = java.util.concurrent.atomic.AtomicInteger(0)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val _shrinkPdfUiState = MutableStateFlow<ShrinkPdfUiState>(ShrinkPdfUiState.Idle)
    val shrinkPdfUiState: StateFlow<ShrinkPdfUiState> = _shrinkPdfUiState.asStateFlow()
    private var activeShrinkTempFile: File? = null
    private var shrinkPdfJob: kotlinx.coroutines.Job? = null

    init {
        viewModelScope.launch {
            _targetSubfolder.value = settingsRepository.targetSubfolder.first()
        }
        updatePublicFolderSize()
        registerNetworkRecoveryCallback()
        // Automatically sweep any previously failed/pending Drive uploads shortly after app launch
        viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(2500L)
            scheduleAutoRetryPendingUploads(reason = "app_launch", immediate = true)
        }
    }

    private fun isInternetAvailable(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val activeNetwork = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (_: Exception) {
            true
        }
    }

    private fun isLocalLanAvailable(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val activeNetwork = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private suspend fun isNetworkAvailableForActiveBackend(): Boolean {
        return when (settingsRepository.storageBackendMode.first()) {
            StorageBackendMode.LOCAL_PC -> {
                val cfg = settingsRepository.localPcConfig.first()
                cfg.host.trim() == "127.0.0.1" || isLocalLanAvailable()
            }
            StorageBackendMode.GOOGLE_DRIVE -> isInternetAvailable()
        }
    }

    private suspend fun isSyncBackendConfigured(): Boolean {
        return when (settingsRepository.storageBackendMode.first()) {
            StorageBackendMode.LOCAL_PC -> {
                val cfg = settingsRepository.localPcConfig.first()
                cfg.isConfiguredAndPaired && LocalPcSecureStorage.loadCredentials(context) != null
            }
            StorageBackendMode.GOOGLE_DRIVE -> !settingsRepository.googleEmail.first().isNullOrBlank()
        }
    }

    private fun registerNetworkRecoveryCallback() {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    autoRetryAttemptCount.set(0)
                    scheduleAutoRetryPendingUploads(reason = "network_available", immediate = true)
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                        _autoRetrySyncState.value is AutoRetrySyncState.WaitingForNetwork
                    ) {
                        autoRetryAttemptCount.set(0)
                        scheduleAutoRetryPendingUploads(reason = "network_validated", immediate = true)
                    }
                }

                override fun onLost(network: Network) {
                    viewModelScope.launch(Dispatchers.IO) {
                        if (!isInternetAvailable()) {
                            val pending = getEligibleAutoRetryDocuments()
                            if (pending.isNotEmpty() && !isAutoRetrySweeping.get()) {
                                synchronized(autoRetryLock) {
                                    autoRetryJob?.cancel()
                                }
                                _autoRetrySyncState.value = AutoRetrySyncState.WaitingForNetwork(pending.size)
                            }
                        }
                    }
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (e: Exception) {
            android.util.Log.w("HomeViewModel", "Unable to register NetworkCallback: ${e.message}")
        }
    }

    private fun unregisterNetworkRecoveryCallback() {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            networkCallback?.let { cm?.unregisterNetworkCallback(it) }
            networkCallback = null
        } catch (_: Exception) {}
    }

    fun onAppForegrounded() {
        autoRetryAttemptCount.set(0)
        scheduleAutoRetryPendingUploads(reason = "app_resumed", immediate = true)
    }

    fun triggerPendingAutoRetryNow() {
        autoRetryAttemptCount.set(0)
        scheduleAutoRetryPendingUploads(reason = "manual_trigger", immediate = true)
    }

    private suspend fun getEligibleAutoRetryDocuments(): List<DocumentEntity> {
        val docs = try {
            database.documentDao().getAllDocuments().first()
        } catch (_: Exception) {
            emptyList()
        }
        val pendingPassportPrefs = context.getSharedPreferences("passport_pending_targets", Context.MODE_PRIVATE)
        val pendingUploadPrefs = context.getSharedPreferences("pending_upload_targets", Context.MODE_PRIVATE)
        return docs.filter { doc ->
            if (doc.isUploaded) return@filter false
            // Passport photos saved locally ("Save Phone" without Drive) are NOT in passport_pending_targets
            val isPassportDoc = doc.documentType.startsWith("Passport", ignoreCase = true)
            if (isPassportDoc && !pendingPassportPrefs.contains(doc.fileName)) {
                return@filter false
            }
            // Compressed PDFs/Images & Print Studio jobs saved locally (without Drive upload) are NOT in pending_upload_targets
            val isExplicitTargetToolDoc = doc.documentType.equals("Compressed PDF", ignoreCase = true) ||
                doc.documentType.equals("Compressed Image", ignoreCase = true) ||
                doc.documentType.equals("Print Studio", ignoreCase = true)
            if (isExplicitTargetToolDoc && !pendingUploadPrefs.contains(doc.fileName)) {
                return@filter false
            }
            resolveLocalFileForRetry(doc) != null
        }
    }

    private fun resolveLocalFileForRetry(doc: DocumentEntity): File? {
        val direct = File(doc.localFilePath)
        if (direct.exists() && direct.length() > 0L) return direct
        val fallback = File(context.filesDir, doc.fileName)
        if (fallback.exists() && fallback.length() > 0L) return fallback
        val baseName = doc.fileName.substringBeforeLast(".")
        for (ext in listOf("pdf", "webp", "jpeg", "jpg")) {
            val candidate = File(context.filesDir, "$baseName.$ext")
            if (candidate.exists() && candidate.length() > 0L) return candidate
        }
        return null
    }

    private fun scheduleAutoRetryPendingUploads(reason: String, immediate: Boolean = false) {
        // Never cancel an active mid-flight Drive upload; instead request a follow-up sweep right after it finishes
        if (isAutoRetrySweeping.get()) {
            pendingResweepRequested.set(true)
            return
        }
        synchronized(autoRetryLock) {
            if (isAutoRetrySweeping.get()) {
                pendingResweepRequested.set(true)
                return
            }
            autoRetryJob?.cancel()
            autoRetryJob = viewModelScope.launch(Dispatchers.IO) {
                val backoffScheduleSec = listOf(10, 25, 60, 120, 180, 300)
                var nextImmediate = immediate

                while (true) {
                    if (!isSyncBackendConfigured()) {
                        DriveAutoSyncScheduler.cancelPendingSync(context)
                        _autoRetrySyncState.value = AutoRetrySyncState.Idle
                        return@launch
                    }

                    val pendingDocs = getEligibleAutoRetryDocuments().filter { it.id !in inFlightDocIds }
                    if (pendingDocs.isEmpty()) {
                        if (inFlightDocIds.isEmpty()) {
                            autoRetryAttemptCount.set(0)
                            DriveAutoSyncScheduler.cancelPendingSync(context)
                            _autoRetrySyncState.value = AutoRetrySyncState.Idle
                        }
                        return@launch
                    }

                    // Guarantee closed-app & reboot survival via OS-managed Android WorkManager
                    DriveAutoSyncScheduler.enqueuePendingSync(context)

                    if (!isNetworkAvailableForActiveBackend()) {
                        _autoRetrySyncState.value = AutoRetrySyncState.WaitingForNetwork(pendingDocs.size)
                        return@launch
                    }

                    if (nextImmediate) {
                        kotlinx.coroutines.delay(1500L)
                        nextImmediate = false
                    } else {
                        val currentAttempt = autoRetryAttemptCount.get()
                        if (currentAttempt >= backoffScheduleSec.size) {
                            _autoRetrySyncState.value = AutoRetrySyncState.Idle
                            return@launch
                        }
                        val delaySec = backoffScheduleSec[currentAttempt]
                        val nextAttemptNumber = currentAttempt + 1
                        for (secLeft in delaySec downTo 1) {
                            if (!isNetworkAvailableForActiveBackend()) {
                                _autoRetrySyncState.value = AutoRetrySyncState.WaitingForNetwork(pendingDocs.size)
                                return@launch
                            }
                            _autoRetrySyncState.value = AutoRetrySyncState.Scheduled(
                                pendingCount = pendingDocs.size,
                                attempt = nextAttemptNumber,
                                nextRetryDelaySec = secLeft
                            )
                            kotlinx.coroutines.delay(1000L)
                        }
                    }

                    val shouldContinueLoop = runAutoRetrySweep(reason)
                    if (!shouldContinueLoop) {
                        return@launch
                    }
                    if (pendingResweepRequested.getAndSet(false)) {
                        nextImmediate = true
                    }
                }
            }
        }
    }

    /**
     * Executes a single sequential retry sweep over all pending documents.
     * Returns true if pending documents remain and the coordinator should schedule another backoff cycle.
     */
    private suspend fun runAutoRetrySweep(reason: String): Boolean {
        if (!isAutoRetrySweeping.compareAndSet(false, true)) {
            pendingResweepRequested.set(true)
            return false
        }
        try {
            if (!isSyncBackendConfigured()) {
                _autoRetrySyncState.value = AutoRetrySyncState.Idle
                return false
            }
            val pendingDocs = getEligibleAutoRetryDocuments().filter { it.id !in inFlightDocIds }
            if (pendingDocs.isEmpty()) {
                autoRetryAttemptCount.set(0)
                _autoRetrySyncState.value = AutoRetrySyncState.Idle
                return false
            }
            if (!isNetworkAvailableForActiveBackend()) {
                _autoRetrySyncState.value = AutoRetrySyncState.WaitingForNetwork(pendingDocs.size)
                return false
            }

            autoRetryAttemptCount.incrementAndGet()
            var syncedInSweep = 0

            for ((idx, doc) in pendingDocs.withIndex()) {
                if (!isNetworkAvailableForActiveBackend()) {
                    val remaining = getEligibleAutoRetryDocuments().size
                    _autoRetrySyncState.value = AutoRetrySyncState.WaitingForNetwork(remaining.coerceAtLeast(1))
                    return false
                }
                if (!inFlightDocIds.add(doc.id)) {
                    continue
                }
                try {
                    val file = resolveLocalFileForRetry(doc) ?: continue
                    val remainingCount = (pendingDocs.size - idx).coerceAtLeast(1)
                    _autoRetrySyncState.value = AutoRetrySyncState.RetryingNow(
                        pendingCount = remainingCount,
                        activeLabel = doc.personName.ifBlank { doc.fileName }
                    )

                    val isPdf = doc.fileName.endsWith(".pdf", ignoreCase = true)
                    val uploadFormat = if (isPdf) UploadFormat.PDF else UploadFormat.JPEG
                    val existingQueueItem = _activeQueue.value.find { it.docId == doc.id }
                    val queueId = existingQueueItem?.id ?: java.util.UUID.randomUUID().toString()

                    if (existingQueueItem != null) {
                        _activeQueue.update { list ->
                            list.map { item ->
                                if (item.id == queueId) {
                                    item.copy(
                                        personName = doc.personName,
                                        documentType = doc.documentType,
                                        status = "Auto-retrying Drive upload...",
                                        phase = QueueItemPhase.PROCESSING,
                                        format = uploadFormat
                                    )
                                } else item
                            }
                        }
                    } else {
                        _activeQueue.update {
                            it + QueueItem(
                                id = queueId,
                                personName = doc.personName,
                                documentType = doc.documentType,
                                status = "Auto-retrying Drive upload...",
                                phase = QueueItemPhase.PROCESSING,
                                format = uploadFormat,
                                docId = doc.id
                            )
                        }
                    }

                    val uploaded = executeBackgroundUpload(
                        context = context,
                        queueId = queueId,
                        compressedFile = file,
                        checkedPersonName = doc.personName,
                        checkedDocumentType = doc.documentType,
                        format = uploadFormat,
                        existingDocId = doc.id,
                        isAutoRetrySweep = true
                    )
                    if (uploaded) {
                        syncedInSweep++
                    }
                } finally {
                    inFlightDocIds.remove(doc.id)
                }
            }

            val stillPending = getEligibleAutoRetryDocuments()
            if (stillPending.isEmpty()) {
                autoRetryAttemptCount.set(0)
                DriveAutoSyncScheduler.cancelPendingSync(context)
                _autoRetrySyncState.value = AutoRetrySyncState.Idle
                if (syncedInSweep > 0) {
                    val targetLabel = if (storageBackendMode.value == StorageBackendMode.LOCAL_PC) {
                        "PC Local Drive"
                    } else {
                        "Google Drive"
                    }
                    postStatusMessage(
                        "Auto-synced $syncedInSweep pending upload${if (syncedInSweep == 1) "" else "s"} to $targetLabel!",
                        StatusBannerTone.SUCCESS
                    )
                }
                return false
            } else if (!isNetworkAvailableForActiveBackend()) {
                DriveAutoSyncScheduler.enqueuePendingSync(context)
                _autoRetrySyncState.value = AutoRetrySyncState.WaitingForNetwork(stillPending.size)
                return false
            }
            DriveAutoSyncScheduler.enqueuePendingSync(context)
            return true
        } finally {
            isAutoRetrySweeping.set(false)
        }
    }

    fun setTargetSubfolder(name: String) {
        _targetSubfolder.value = name
        viewModelScope.launch {
            settingsRepository.setTargetSubfolder(name)
        }
    }

    private val subFolderCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val subFolderMutex = kotlinx.coroutines.sync.Mutex()
    private val backgroundUploadMutex = kotlinx.coroutines.sync.Mutex()

    private suspend fun getCachedOrFetchSubFolder(token: String, subFolderName: String, parentId: String): String {
        val trimmedSubFolder = subFolderName.trim()
        if (trimmedSubFolder.isEmpty()) {
            return parentId
        }

        // Avoid creating a nested subfolder with the exact same name as the selected destination folder itself
        try {
            val destinationFolderName = settingsRepository.driveFolderName.first()
            if (trimmedSubFolder.equals(destinationFolderName.trim(), ignoreCase = true)) {
                android.util.Log.d("HomeViewModel", "Target subfolder '$trimmedSubFolder' is same as destination folder. Skipping nested folder creation.")
                return parentId
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        val cacheKey = "$parentId:${trimmedSubFolder.lowercase()}"
        subFolderCache[cacheKey]?.let { return it }
        
        subFolderMutex.lock()
        try {
            subFolderCache[cacheKey]?.let { return it }
            val subFolderId = retryIO(times = 3) { 
                GoogleDriveClient.getOrCreateFolder(token, trimmedSubFolder, parentId) 
            }
            if (subFolderId != null) {
                subFolderCache[cacheKey] = subFolderId
                return subFolderId
            }
            return parentId
        } finally {
            subFolderMutex.unlock()
        }
    }

    private suspend fun <T> withPcAutoReconnect(
        initialConfig: LocalPcServerConfig,
        onConfigUpdated: ((LocalPcServerConfig) -> Unit)? = null,
        block: suspend (LocalPcServerConfig) -> T
    ): T {
        return LocalPcDiscoveryManager.runWithAutoReconnect(
            context = context,
            settingsRepository = settingsRepository,
            initialConfig = initialConfig,
            onReconnected = { updated ->
                onConfigUpdated?.invoke(updated)
                postStatusMessage("Reconnected to PC (${updated.host})", StatusBannerTone.SUCCESS)
            },
            block = block
        )
    }

    private suspend fun getCachedOrFetchPcSubFolder(
        pcConfig: LocalPcServerConfig,
        creds: com.example.data.LocalPcCredentials,
        subFolderName: String,
        parentId: String
    ): String {
        val trimmedSubFolder = subFolderName.trim()
        if (trimmedSubFolder.isEmpty()) return parentId

        try {
            val destinationFolderName = settingsRepository.pcFolderName.first()
            if (trimmedSubFolder.equals(destinationFolderName.trim(), ignoreCase = true)) {
                return parentId
            }
        } catch (_: Exception) {}

        val cacheKey = "pc:${pcConfig.host}:${pcConfig.port}:$parentId:${trimmedSubFolder.lowercase()}"
        subFolderCache[cacheKey]?.let { return it }

        subFolderMutex.lock()
        try {
            subFolderCache[cacheKey]?.let { return it }
            val subFolderId = retryIO(times = 2) {
                withPcAutoReconnect(pcConfig) { activeCfg ->
                    LocalPcDriveClient.getOrCreateFolder(activeCfg, creds, trimmedSubFolder, parentId)
                }
            }
            if (subFolderId != null) {
                subFolderCache[cacheKey] = subFolderId
                return subFolderId
            }
            return parentId
        } finally {
            subFolderMutex.unlock()
        }
    }

    // Active background processing/upload tasks queue
    data class QueueItem(
        val id: String,
        val personName: String,
        val documentType: String,
        val format: UploadFormat,
        val status: String,
        val phase: QueueItemPhase = QueueItemPhase.PROCESSING,
        val timestamp: Long = System.currentTimeMillis(),
        val docId: Int? = null
    )

    private val _activeQueue = MutableStateFlow<List<QueueItem>>(emptyList())
    val activeQueue = _activeQueue.asStateFlow()

    fun clearActiveQueue() {
        _activeQueue.update { q ->
            q.filter { !it.phase.isTerminal }
        }
    }

    val nameBeforeType = settingsRepository.nameBeforeType
        .stateIn(viewModelScope, SharingStarted.Lazily, true)

    fun updateNameBeforeType(nameBefore: Boolean) {
        viewModelScope.launch {
            settingsRepository.setNameBeforeType(nameBefore)
        }
    }

    private val _statusBannerState = MutableStateFlow<StatusBannerState>(StatusBannerState.Hidden)
    val statusBannerState: StateFlow<StatusBannerState> = _statusBannerState.asStateFlow()

    val isProcessing: StateFlow<Boolean> = _statusBannerState
        .map { it is StatusBannerState.Processing }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val statusMessage: StateFlow<String> = _statusBannerState
        .map { state ->
            when (state) {
                StatusBannerState.Hidden -> ""
                is StatusBannerState.Processing -> state.message
                is StatusBannerState.Visible -> state.message
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val statusBannerTone: StateFlow<StatusBannerTone> = _statusBannerState
        .map { state ->
            when (state) {
                StatusBannerState.Hidden -> StatusBannerTone.INFO
                is StatusBannerState.Processing -> StatusBannerTone.INFO
                is StatusBannerState.Visible -> state.tone
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, StatusBannerTone.INFO)

    private fun postProcessing(message: String) {
        _statusBannerState.value = StatusBannerState.Processing(message.ifBlank { "Optimizing & processing document..." })
    }

    private fun clearProcessingIfActive() {
        _statusBannerState.update { state ->
            if (state is StatusBannerState.Processing) StatusBannerState.Hidden else state
        }
    }

    private fun postStatusMessage(message: String, tone: StatusBannerTone = inferBannerTone(message)) {
        if (message.isBlank()) {
            _statusBannerState.value = StatusBannerState.Hidden
        } else {
            _statusBannerState.value = StatusBannerState.Visible(message = message, tone = tone)
        }
    }

    private fun inferBannerTone(message: String): StatusBannerTone {
        if (message.isBlank()) return StatusBannerTone.INFO
        val lower = message.lowercase()
        return when {
            lower.contains("error") || lower.contains("failed") || lower.contains("unauthorized") -> StatusBannerTone.ERROR
            lower.contains("warning") || lower.contains("saved locally") || lower.contains("revoked") || lower.contains("deleted") -> StatusBannerTone.WARNING
            lower.contains("success") || lower.contains("approved") || lower.contains("complete") || lower.contains("reset") || lower.contains("updated") || lower.contains("created") -> StatusBannerTone.SUCCESS
            else -> StatusBannerTone.INFO
        }
    }

    fun clearStatusMessage() {
        _statusBannerState.value = StatusBannerState.Hidden
    }

    fun runDiagnostics() {
        viewModelScope.launch {
            addDbLog("=== RUNNING SYSTEM SELF-DIAGNOSTICS ===")
            val currentLoggedInEmail = googleEmail.value?.trim()?.lowercase() ?: ""
            addDbLog("Logged-in Google account: '$currentLoggedInEmail'")
            
            val localMemoryRecord = _allUsers.value.find { it.email.trim().lowercase() == currentLoggedInEmail }
            if (localMemoryRecord != null) {
                addDbLog("Local memory state has user record: Approved=${localMemoryRecord.isApproved}, Admin=${localMemoryRecord.isAdmin}, Status='${localMemoryRecord.status}', Bound DeviceId='${localMemoryRecord.deviceId}'")
            } else {
                addDbLog("No user record in local memory list.")
            }

            firestore.collection("dasmo_scanner_users").get()
                .addOnSuccessListener { snapshot ->
                    addDbLog("Firestore Connection: SUCCESS! Loaded ${snapshot.size()} documents from 'users' collection.")
                    val matching = snapshot.documents.find { it.id.trim().lowercase() == currentLoggedInEmail }
                    if (matching != null) {
                        addDbLog("Match found for email document 'users/${matching.id}':")
                        addDbLog("  - email field: '${matching.getString("email")}'")
                        addDbLog("  - dasmo_isApproved: ${matching.getBoolean("dasmo_isApproved")} (isApproved: ${matching.getBoolean("isApproved")})")
                        addDbLog("  - dasmo_isAdmin: ${matching.getBoolean("dasmo_isAdmin")} (isAdmin: ${matching.getBoolean("isAdmin")})")
                        addDbLog("  - dasmo_role: '${matching.getString("dasmo_role")}' (role: '${matching.getString("role")}')")
                        addDbLog("  - dasmo_status: '${matching.getString("dasmo_status")}' (status: '${matching.getString("status")}')")
                        addDbLog("  - dasmo_deviceId: '${matching.getString("dasmo_deviceId")}' (deviceId: '${matching.getString("deviceId")}')")
                        addDbLog("  - appTag field: '${matching.getString("appTag")}'")
                    } else {
                        addDbLog("Document 'users/$currentLoggedInEmail' does NOT exist in Firestore 'users' collection. If you signed in, a new record should have been created.")
                    }
                }
                .addOnFailureListener { e ->
                    addDbLog("Firestore Read FAILED: ${e.message}")
                    addDbLog("Troubleshooting: This usually indicates either Firebase Firestore is not provisioned, has restrictive Security Rules (Permission Denied), or is bound to a different google-services.json file.")
                }
        }
    }

    private val _newRequestNotification = MutableStateFlow<String?>(null)
    val newRequestNotification = _newRequestNotification.asStateFlow()

    fun dismissNewRequestNotification() {
        _newRequestNotification.value = null
    }

    private val _pendingDocuments = MutableStateFlow<List<PendingDocument>>(emptyList())
    val pendingDocument: StateFlow<PendingDocument?> = _pendingDocuments.map { it.firstOrNull() }
        .stateIn(viewModelScope, SharingStarted.Lazily, null)

    // Google Drive folder selection session state machine
    private val _folderBrowserState = MutableStateFlow(DriveFolderBrowserState())
    val folderBrowserState: StateFlow<DriveFolderBrowserState> = _folderBrowserState.asStateFlow()

    val currentFolderId: StateFlow<String> = _folderBrowserState
        .map { it.currentFolderId }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "root")

    val currentFolderName: StateFlow<String> = _folderBrowserState
        .map { it.currentFolderName }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "My Drive")

    val folderPathStack: StateFlow<List<GoogleDriveFolder>> = _folderBrowserState
        .map { it.pathStack }
        .stateIn(viewModelScope, SharingStarted.Eagerly, listOf(GoogleDriveFolder("root", "My Drive")))

    val subfolders: StateFlow<List<GoogleDriveFolder>> = _folderBrowserState
        .map { it.subfolders }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val isFolderLoading: StateFlow<Boolean> = _folderBrowserState
        .map { it.isLoading }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val folderError: StateFlow<String?> = _folderBrowserState
        .map { it.errorMessage }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val folderDiagnostic: StateFlow<FolderBrowserAsyncState.DiagnosticNotice?> = _folderBrowserState
        .map { it.diagnosticNotice }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun clearFolderError() {
        _folderBrowserState.update { state ->
            if (state.asyncState is FolderBrowserAsyncState.Error ||
                state.asyncState is FolderBrowserAsyncState.DiagnosticNotice) {
                state.copy(asyncState = FolderBrowserAsyncState.Idle)
            } else state
        }
    }

    private val _recoveryIntent = MutableStateFlow<android.content.Intent?>(null)
    val recoveryIntent = _recoveryIntent.asStateFlow()

    fun clearRecoveryIntent() {
        _recoveryIntent.value = null
    }

    private val _driveFilesUiState = MutableStateFlow<DriveFilesUiState>(DriveFilesUiState.Idle)
    val driveFilesUiState: StateFlow<DriveFilesUiState> = _driveFilesUiState.asStateFlow()

    val driveFiles: StateFlow<List<com.example.network.DriveFile>> = _driveFilesUiState
        .map { it.currentFiles }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val isDriveFilesLoading: StateFlow<Boolean> = _driveFilesUiState
        .map { it.isLoading }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val driveFilesError: StateFlow<String?> = _driveFilesUiState
        .map { it.errorMessage }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun fetchDriveFiles(context: Context) {
        viewModelScope.launch {
            val mode = settingsRepository.storageBackendMode.first()
            if (mode == StorageBackendMode.LOCAL_PC) {
                val pcConfig = settingsRepository.localPcConfig.first()
                val creds = LocalPcSecureStorage.loadCredentials(context)
                if (!pcConfig.isConfiguredAndPaired || creds == null) {
                    _driveFilesUiState.value = DriveFilesUiState.Idle
                    return@launch
                }
                val previousFiles = _driveFilesUiState.value.currentFiles
                _driveFilesUiState.value = DriveFilesUiState.Loading(cachedFiles = previousFiles)
                try {
                    val rootFolderId = settingsRepository.pcFolderId.first().ifBlank { LocalPcServerSpec.ROOT_FOLDER_ID }
                    val rootNameStr = settingsRepository.pcFolderName.first().ifBlank { pcConfig.rootLabel }
                    var activePcConfig = pcConfig
                    val (direct, subFolderDefs) = coroutineScope {
                        val directDeferred = async(Dispatchers.IO) {
                            withPcAutoReconnect(activePcConfig, { activePcConfig = it }) { cfg ->
                                LocalPcDriveClient.listFiles(cfg, creds, rootFolderId)
                            }.also { list ->
                                list.forEach { it.folderName = rootNameStr }
                            }
                        }
                        val subFoldersDeferred = async(Dispatchers.IO) {
                            withPcAutoReconnect(activePcConfig, { activePcConfig = it }) { cfg ->
                                LocalPcDriveClient.listFolders(cfg, creds, rootFolderId)
                            }
                        }
                        Pair(directDeferred.await(), subFoldersDeferred.await())
                    }

                    val combined = mutableListOf<com.example.network.DriveFile>()
                    combined.addAll(direct)

                    val limitedSubfolders = subFolderDefs.take(12)
                    val subFilesLists = coroutineScope {
                        limitedSubfolders.map { folder ->
                            async(Dispatchers.IO) {
                                try {
                                    LocalPcDriveClient.listFiles(activePcConfig, creds, folder.id).also { list ->
                                        list.forEach { it.folderName = folder.name }
                                    }
                                } catch (_: Exception) {
                                    emptyList()
                                }
                            }
                        }.awaitAll()
                    }
                    subFilesLists.forEach { combined.addAll(it) }

                    val sorted = combined.sortedByDescending { it.createdTime ?: "" }
                    _driveFilesUiState.value = DriveFilesUiState.Success(files = sorted)
                } catch (e: Exception) {
                    e.printStackTrace()
                    _driveFilesUiState.value = DriveFilesUiState.Error(
                        message = e.localizedMessage ?: e.message ?: "Unable to reach Local PC Server on Wi-Fi",
                        cachedFiles = previousFiles
                    )
                }
                return@launch
            }

            val email = googleEmail.value
            if (email.isNullOrEmpty()) {
                _driveFilesUiState.value = DriveFilesUiState.Idle
                return@launch
            }
            val previousFiles = _driveFilesUiState.value.currentFiles
            _driveFilesUiState.value = DriveFilesUiState.Loading(cachedFiles = previousFiles)
            try {
                val obtainedToken = getAccessToken(context, email)
                if (obtainedToken != null) {
                    val rootFolderId = settingsRepository.driveFolderId.first()
                    val rootNameStr = settingsRepository.driveFolderName.first() ?: "My Drive"

                    // 1. Fetch direct files & immediate subfolders in parallel
                    val (direct, subFolderDefs) = coroutineScope {
                        val directDeferred = async(Dispatchers.IO) {
                            GoogleDriveClient.listFiles(obtainedToken, rootFolderId).also { list ->
                                list.forEach { it.folderName = rootNameStr }
                            }
                        }
                        val subFoldersDeferred = async(Dispatchers.IO) {
                            GoogleDriveClient.listFolders(obtainedToken, rootFolderId)
                        }
                        Pair(directDeferred.await(), subFoldersDeferred.await())
                    }

                    val combined = mutableListOf<com.example.network.DriveFile>()
                    combined.addAll(direct)

                    // 2. Fetch files across up to 10 recent subfolders concurrently
                    val limitedSubfolders = subFolderDefs.take(10)
                    val subFilesLists = coroutineScope {
                        limitedSubfolders.map { folder ->
                            async(Dispatchers.IO) {
                                try {
                                    GoogleDriveClient.listFiles(obtainedToken, folder.id).also { list ->
                                        list.forEach { it.folderName = folder.name }
                                    }
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                    emptyList()
                                }
                            }
                        }.awaitAll()
                    }
                    subFilesLists.forEach { combined.addAll(it) }

                    val sorted = combined.sortedByDescending { it.createdTime ?: "" }
                    _driveFilesUiState.value = DriveFilesUiState.Success(files = sorted)
                } else {
                    _driveFilesUiState.value = DriveFilesUiState.Error(
                        message = "Failed to obtain credentials",
                        cachedFiles = previousFiles
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _driveFilesUiState.value = DriveFilesUiState.Error(
                    message = e.localizedMessage ?: e.message ?: "Unknown Drive error",
                    cachedFiles = previousFiles
                )
            }
        }
    }

    fun setStorageBackendMode(context: Context, mode: StorageBackendMode) {
        viewModelScope.launch {
            settingsRepository.setStorageBackendMode(mode)
            subFolderCache.clear()
            val rootLabel = if (mode == StorageBackendMode.LOCAL_PC) {
                settingsRepository.localPcConfig.first().rootLabel.ifBlank { "PC Root" }
            } else {
                "My Drive"
            }
            _folderBrowserState.value = DriveFolderBrowserState(
                pathStack = listOf(GoogleDriveFolder(LocalPcServerSpec.ROOT_FOLDER_ID, rootLabel))
            )
            _driveFilesUiState.value = DriveFilesUiState.Idle
            fetchDriveFiles(context)
            autoRetryAttemptCount.set(0)
            scheduleAutoRetryPendingUploads(reason = "backend_switched_${mode.storageKey}", immediate = true)
        }
    }

    fun resetFolderBrowserToActiveRoot() {
        viewModelScope.launch {
            val mode = settingsRepository.storageBackendMode.first()
            val rootLabel = if (mode == StorageBackendMode.LOCAL_PC) {
                settingsRepository.localPcConfig.first().rootLabel.ifBlank { "PC Root" }
            } else {
                "My Drive"
            }
            _folderBrowserState.value = DriveFolderBrowserState(
                pathStack = listOf(GoogleDriveFolder(LocalPcServerSpec.ROOT_FOLDER_ID, rootLabel))
            )
        }
    }

    fun scanLanForPcServers(context: Context) {
        viewModelScope.launch {
            _isScanningPcServers.value = true
            _pcConnectionUiState.value = PcConnectionUiState.Scanning
            try {
                val found = LocalPcDiscoveryManager.scanLanForPcServers(context)
                _discoveredPcServers.value = found
                _pcConnectionUiState.value = if (found.isEmpty()) {
                    PcConnectionUiState.Error("No PC server found on Wi-Fi. Make sure DASMO PC Server is running on the same Wi-Fi, or enter IP manually.")
                } else {
                    PcConnectionUiState.Idle
                }
            } catch (e: Exception) {
                _pcConnectionUiState.value = PcConnectionUiState.Error(
                    e.localizedMessage ?: e.message ?: "Wi-Fi discovery failed"
                )
            } finally {
                _isScanningPcServers.value = false
            }
        }
    }

    fun pairWithLocalPc(
        context: Context,
        hostInput: String,
        portInput: String,
        pinInput: String,
        useHttps: Boolean,
        pinnedCertSha256: String = "",
        switchToLocalAfterPair: Boolean = true,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val parsed = LocalPcServerSpec.parseHostAndPort(hostInput, portInput)
        if (parsed == null) {
            val msg = "Enter a valid local Wi-Fi IP (e.g. 192.168.1.50) and port (1024-65535)."
            _pcConnectionUiState.value = PcConnectionUiState.Error(msg)
            onResult(false, msg)
            return
        }
        val cleanPin = LocalPcServerSpec.normalizePin(pinInput)
        if (cleanPin.length != 6) {
            val msg = "Enter the 6-digit pairing PIN displayed on your PC server."
            _pcConnectionUiState.value = PcConnectionUiState.Error(msg)
            onResult(false, msg)
            return
        }

        val (host, port) = parsed
        viewModelScope.launch {
            _pcConnectionUiState.value = PcConnectionUiState.Pairing
            try {
                val deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifEmpty { "DASMO Android" }
                val result = LocalPcDriveClient.pairWithPin(
                    host = host,
                    port = port,
                    useHttps = useHttps,
                    pin = cleanPin,
                    deviceName = deviceLabel,
                    pinnedCertSha256 = pinnedCertSha256
                )
                LocalPcSecureStorage.saveCredentials(context, result.credentials)
                settingsRepository.saveLocalPcConfig(result.config)
                settingsRepository.setPcFolder(LocalPcServerSpec.ROOT_FOLDER_ID, result.config.rootLabel)

                val health = try {
                    LocalPcDriveClient.verifyAuthenticatedSession(result.config, result.credentials)
                } catch (_: Exception) {
                    PcServerHealth(
                        serverName = result.config.displayName,
                        rootLabel = result.config.rootLabel,
                        protocolVersion = LocalPcServerSpec.PROTOCOL_VERSION,
                        useHttps = result.config.useHttps,
                        certFingerprintSha256 = result.config.certFingerprintSha256,
                        freeSpaceBytes = -1L,
                        pairedDevicesCount = 1
                    )
                }

                _pcConnectionUiState.value = PcConnectionUiState.Connected(health)
                if (switchToLocalAfterPair) {
                    setStorageBackendMode(context, StorageBackendMode.LOCAL_PC)
                }
                loadPcDrives(context, silent = true)
                val successMsg = "Paired securely with ${result.config.displayName} (${result.config.rootLabel})"
                postStatusMessage(successMsg, StatusBannerTone.SUCCESS)
                onResult(true, successMsg)
            } catch (e: Exception) {
                e.printStackTrace()
                val errMsg = e.localizedMessage ?: e.message ?: "Pairing failed"
                _pcConnectionUiState.value = PcConnectionUiState.Error(errMsg)
                onResult(false, errMsg)
            }
        }
    }

    fun testLocalPcConnection(context: Context) {
        viewModelScope.launch {
            val config = settingsRepository.localPcConfig.first()
            val creds = LocalPcSecureStorage.loadCredentials(context)
            if (!config.isConfiguredAndPaired || creds == null) {
                _pcConnectionUiState.value = PcConnectionUiState.Error("PC Server is not paired yet.")
                return@launch
            }
            _pcConnectionUiState.value = PcConnectionUiState.Testing
            try {
                var activeConfig = config
                val health = withPcAutoReconnect(config, { activeConfig = it }) { cfg ->
                    LocalPcDriveClient.verifyAuthenticatedSession(cfg, creds)
                }
                val newRootLabel = health.rootLabel.ifBlank { activeConfig.rootLabel }
                val rootChanged = !newRootLabel.equals(activeConfig.rootLabel, ignoreCase = true)
                settingsRepository.saveLocalPcConfig(
                    activeConfig.copy(
                        serverName = health.serverName.ifBlank { activeConfig.serverName },
                        rootLabel = newRootLabel,
                        serverId = health.serverId.ifBlank { activeConfig.serverId }
                    )
                )
                if (rootChanged) {
                    val currentPcFolderId = settingsRepository.pcFolderId.first()
                    if (currentPcFolderId.equals(LocalPcServerSpec.ROOT_FOLDER_ID, ignoreCase = true)) {
                        settingsRepository.setPcFolder(LocalPcServerSpec.ROOT_FOLDER_ID, newRootLabel)
                    }
                    subFolderCache.clear()
                }
                _pcConnectionUiState.value = PcConnectionUiState.Connected(health)
                loadPcDrives(context, silent = true)
                postStatusMessage("PC Server online: ${health.serverName} ($newRootLabel)", StatusBannerTone.SUCCESS)
            } catch (e: Exception) {
                val errMsg = e.localizedMessage ?: e.message ?: "Could not reach PC server on Wi-Fi"
                _pcConnectionUiState.value = PcConnectionUiState.Error(errMsg)
                postStatusMessage("PC connection failed: $errMsg", StatusBannerTone.ERROR)
            }
        }
    }

    fun loadPcDrives(context: Context, silent: Boolean = false) {
        viewModelScope.launch {
            val config = settingsRepository.localPcConfig.first()
            val creds = LocalPcSecureStorage.loadCredentials(context)
            if (!config.isConfiguredAndPaired || creds == null) {
                _pcDrives.value = emptyList()
                return@launch
            }
            _isLoadingPcDrives.value = true
            try {
                val drives = withPcAutoReconnect(config) { cfg ->
                    LocalPcDriveClient.listDrives(cfg, creds)
                }
                _pcDrives.value = drives
            } catch (e: Exception) {
                if (!silent) {
                    val rawMsg = e.localizedMessage ?: e.message ?: "Could not load PC drives"
                    val friendlyMsg = if (rawMsg.contains("(404)") || rawMsg.contains("Unknown API endpoint", ignoreCase = true)) {
                        "Your PC is running an older server script. Tap \"Send PC Server Kit\" below and replace dasmo_pc_server.py on your PC to enable drive switching."
                    } else {
                        rawMsg
                    }
                    _pcConnectionUiState.value = PcConnectionUiState.Error(friendlyMsg)
                    postStatusMessage(friendlyMsg, StatusBannerTone.ERROR)
                }
            } finally {
                _isLoadingPcDrives.value = false
            }
        }
    }

    fun switchPcDrive(context: Context, volume: PcDriveVolume) {
        if (_isSwitchingPcDrive.value || volume.isActive) return
        viewModelScope.launch {
            val config = settingsRepository.localPcConfig.first()
            val creds = LocalPcSecureStorage.loadCredentials(context)
            if (!config.isConfiguredAndPaired || creds == null) {
                _pcConnectionUiState.value = PcConnectionUiState.Error("PC Server is not paired yet.")
                return@launch
            }
            _isSwitchingPcDrive.value = true
            try {
                var activeConfig = config
                val health = withPcAutoReconnect(config, { activeConfig = it }) { cfg ->
                    LocalPcDriveClient.switchActiveRoot(cfg, creds, volume.path)
                }
                val newRootLabel = health.rootLabel.ifBlank { volume.label }
                settingsRepository.saveLocalPcConfig(
                    activeConfig.copy(
                        serverName = health.serverName.ifBlank { activeConfig.serverName },
                        rootLabel = newRootLabel,
                        serverId = health.serverId.ifBlank { activeConfig.serverId }
                    )
                )
                settingsRepository.setPcFolder(LocalPcServerSpec.ROOT_FOLDER_ID, newRootLabel)
                settingsRepository.clearPcPassportFolder()
                settingsRepository.clearPcPrintFolder()
                subFolderCache.clear()
                _pcConnectionUiState.value = PcConnectionUiState.Connected(health)
                _folderBrowserState.value = DriveFolderBrowserState(
                    pathStack = listOf(GoogleDriveFolder(LocalPcServerSpec.ROOT_FOLDER_ID, newRootLabel))
                )
                if (settingsRepository.storageBackendMode.first() == StorageBackendMode.LOCAL_PC) {
                    fetchSubfolders(context, LocalPcServerSpec.ROOT_FOLDER_ID)
                    fetchDriveFiles(context)
                }
                loadPcDrives(context, silent = true)
                postStatusMessage("Switched PC drive to ${volume.label} (saved for restarts)", StatusBannerTone.SUCCESS)
            } catch (e: Exception) {
                val rawMsg = e.localizedMessage ?: e.message ?: "Failed to switch PC drive"
                val friendlyMsg = if (rawMsg.contains("(404)") || rawMsg.contains("Unknown API endpoint", ignoreCase = true)) {
                    "Your PC is running an older server script. Send the latest PC Server Kit to enable drive switching."
                } else {
                    rawMsg
                }
                _pcConnectionUiState.value = PcConnectionUiState.Error(friendlyMsg)
                postStatusMessage("Could not switch PC drive: $friendlyMsg", StatusBannerTone.ERROR)
            } finally {
                _isSwitchingPcDrive.value = false
            }
        }
    }

    fun unpairLocalPc(context: Context) {
        viewModelScope.launch {
            val config = settingsRepository.localPcConfig.first()
            val creds = LocalPcSecureStorage.loadCredentials(context)
            LocalPcDriveClient.revokeSelf(config, creds)
            LocalPcSecureStorage.clearCredentials(context)
            settingsRepository.clearLocalPcPairing()
            subFolderCache.clear()
            _pcDrives.value = emptyList()
            _pcConnectionUiState.value = PcConnectionUiState.Idle
            _folderBrowserState.value = DriveFolderBrowserState(
                pathStack = listOf(GoogleDriveFolder("root", "My Drive"))
            )
            fetchDriveFiles(context)
            postStatusMessage("Unpaired Local PC Server and switched back to Google Drive.", StatusBannerTone.INFO)
        }
    }

    fun clearPcConnectionNotice() {
        if (_pcConnectionUiState.value is PcConnectionUiState.Error) {
            _pcConnectionUiState.value = PcConnectionUiState.Idle
        }
    }

    fun openRemoteFile(
        context: Context,
        file: com.example.network.DriveFile,
        onError: (String) -> Unit
    ) {
        val link = file.webViewLink
        if (link != null && link.startsWith("dasmo-pc://")) {
            viewModelScope.launch {
                _isOpeningRemoteFile.value = true
                try {
                    val config = settingsRepository.localPcConfig.first()
                    val creds = LocalPcSecureStorage.loadCredentials(context)
                    val remoteId = link.removePrefix("dasmo-pc://")
                    val localCached = withPcAutoReconnect(config) { cfg ->
                        LocalPcDriveClient.downloadFileToCache(
                            context = context,
                            config = cfg,
                            creds = creds,
                            remoteFileId = remoteId,
                            displayFileName = file.name
                        )
                    }
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.provider",
                        localCached
                    )
                    val resolvedMime = file.mimeType.takeIf { it.isNotBlank() && it != "application/octet-stream" }
                        ?: when {
                            file.name.endsWith(".pdf", ignoreCase = true) -> "application/pdf"
                            file.name.endsWith(".png", ignoreCase = true) -> "image/png"
                            file.name.endsWith(".webp", ignoreCase = true) -> "image/webp"
                            file.name.endsWith(".jpg", ignoreCase = true) ||
                                file.name.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
                            else -> "*/*"
                        }
                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, resolvedMime)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(viewIntent)
                } catch (e: Exception) {
                    onError(e.localizedMessage ?: e.message ?: "Unable to open file from PC")
                } finally {
                    _isOpeningRemoteFile.value = false
                }
            }
        } else if (!link.isNullOrBlank()) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (e: Exception) {
                onError("Cannot open link: ${e.message}")
            }
        } else {
            onError("No link available for this file")
        }
    }

    fun updateTargetSize(sizeKb: Int, clearActivePortalRule: Boolean = true) {
        viewModelScope.launch {
            settingsRepository.setTargetSizeKb(
                sizeKb.coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
            )
            if (clearActivePortalRule) {
                val currentPortal = activePortalId.value
                if (currentPortal != null && activePortalRuleId.value != null) {
                    settingsRepository.setActivePortalSelection(currentPortal, null)
                }
            }
            _subfolderAtLastSizeChange.value = _targetSubfolder.value
        }
    }

    fun selectActivePortal(portalId: String?) {
        viewModelScope.launch {
            settingsRepository.setActivePortalSelection(portalId, null)
        }
    }

    fun applyPortalDocumentRule(portalId: String, rule: PortalDocumentPreset) {
        val nextFormat = when (rule.format) {
            PortalRuleFormat.JPEG -> "JPEG"
            PortalRuleFormat.PDF -> "PDF"
            PortalRuleFormat.AUTO -> null
        }
        val seq = if (nextFormat != null) {
            _imageFormatOverride.value = nextFormat
            imageFormatWriteSeq.incrementAndGet()
        } else {
            null
        }
        viewModelScope.launch {
            settingsRepository.setActivePortalSelection(portalId, rule.id)
            settingsRepository.setTargetSizeKb(rule.targetKb)
            if (nextFormat != null && seq != null) {
                settingsRepository.setImageFormat(nextFormat)
                if (imageFormatWriteSeq.get() == seq) {
                    _imageFormatOverride.value = null
                }
            }
            _subfolderAtLastSizeChange.value = _targetSubfolder.value
        }
    }

    fun addPortalProfile(
        portalName: String,
        autoSelect: Boolean = true,
        onResult: ((PortalPresetMutationResult) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val res = settingsRepository.addPortalProfile(portalName)
            if (res.status == com.example.data.PortalPresetMutationStatus.SUCCESS && autoSelect && res.affectedPortalId != null) {
                settingsRepository.setActivePortalSelection(res.affectedPortalId, null)
            }
            onResult?.invoke(res)
        }
    }

    fun renamePortalProfile(
        portalId: String,
        newName: String,
        onResult: ((PortalPresetMutationResult) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val res = settingsRepository.renamePortalProfile(portalId, newName)
            onResult?.invoke(res)
        }
    }

    fun removePortalProfile(
        portalId: String,
        onResult: ((PortalPresetMutationResult) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val res = settingsRepository.removePortalProfile(portalId)
            onResult?.invoke(res)
        }
    }

    fun upsertPortalDocumentRule(
        portalId: String,
        ruleId: String?,
        docName: String,
        targetKb: Int,
        format: PortalRuleFormat,
        applyImmediately: Boolean = false,
        onResult: ((PortalPresetMutationResult) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val res = settingsRepository.upsertPortalDocumentRule(portalId, ruleId, docName, targetKb, format)
            if (res.status == com.example.data.PortalPresetMutationStatus.SUCCESS && applyImmediately && res.affectedRuleId != null) {
                val createdRule = res.profiles.find { it.id == portalId }?.rules?.find { it.id == res.affectedRuleId }
                if (createdRule != null) {
                    applyPortalDocumentRule(portalId, createdRule)
                }
            }
            onResult?.invoke(res)
        }
    }

    fun removePortalDocumentRule(
        portalId: String,
        ruleId: String,
        onResult: ((PortalPresetMutationResult) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val res = settingsRepository.removePortalDocumentRule(portalId, ruleId)
            onResult?.invoke(res)
        }
    }

    fun loadStarterEDistrictPortal(onResult: ((PortalPresetMutationResult) -> Unit)? = null) {
        viewModelScope.launch {
            val res = settingsRepository.loadStarterEDistrictPortal()
            if (res.status == com.example.data.PortalPresetMutationStatus.SUCCESS && res.affectedPortalId != null) {
                settingsRepository.setActivePortalSelection(res.affectedPortalId, null)
            }
            onResult?.invoke(res)
        }
    }

    fun addCustomSizePreset(
        sizeKb: Int,
        alsoSelectAsTarget: Boolean = false,
        onResult: ((PresetMutationResult) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val res = settingsRepository.addCustomSizePreset(sizeKb)
            if (res.status == PresetMutationStatus.SUCCESS && alsoSelectAsTarget) {
                val safeKb = sizeKb.coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
                settingsRepository.setTargetSizeKb(safeKb)
                val currentPortal = activePortalId.value
                if (currentPortal != null && activePortalRuleId.value != null) {
                    settingsRepository.setActivePortalSelection(currentPortal, null)
                }
                _subfolderAtLastSizeChange.value = _targetSubfolder.value
            }
            onResult?.invoke(res)
        }
    }

    fun removeCustomSizePreset(
        sizeKb: Int,
        onResult: ((PresetMutationResult) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val res = settingsRepository.removeCustomSizePreset(sizeKb)
            onResult?.invoke(res)
        }
    }

    fun replaceCustomSizePreset(
        oldKb: Int,
        newKb: Int,
        alsoSelectIfWasTarget: Boolean = true,
        onResult: ((PresetMutationResult) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val res = settingsRepository.replaceCustomSizePreset(oldKb, newKb)
            if (res.status == PresetMutationStatus.SUCCESS && alsoSelectIfWasTarget && targetSizeKb.value == oldKb) {
                val safeKb = newKb.coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
                settingsRepository.setTargetSizeKb(safeKb)
                val currentPortal = activePortalId.value
                if (currentPortal != null && activePortalRuleId.value != null) {
                    settingsRepository.setActivePortalSelection(currentPortal, null)
                }
                _subfolderAtLastSizeChange.value = _targetSubfolder.value
            }
            onResult?.invoke(res)
        }
    }

    fun resetCustomSizePresets() {
        viewModelScope.launch {
            settingsRepository.resetCustomSizePresets()
        }
    }

    fun updatePassportTargetSizeKb(sizeKb: Int) {
        viewModelScope.launch {
            settingsRepository.setPassportTargetSizeKb(sizeKb)
        }
    }

    fun updatePassportDriveFolder(folderId: String, folderName: String) {
        viewModelScope.launch {
            if (settingsRepository.storageBackendMode.first() == StorageBackendMode.LOCAL_PC) {
                settingsRepository.setPcPassportFolder(folderId, folderName)
            } else {
                settingsRepository.setPassportDriveFolder(folderId, folderName)
            }
        }
    }

    fun resetPassportDriveFolder() {
        viewModelScope.launch {
            if (settingsRepository.storageBackendMode.first() == StorageBackendMode.LOCAL_PC) {
                settingsRepository.clearPcPassportFolder()
            } else {
                settingsRepository.clearPassportDriveFolder()
            }
        }
    }

    fun updatePrintDriveFolder(folderId: String, folderName: String) {
        viewModelScope.launch {
            if (settingsRepository.storageBackendMode.first() == StorageBackendMode.LOCAL_PC) {
                settingsRepository.setPcPrintFolder(folderId, folderName)
            } else {
                settingsRepository.setPrintDriveFolder(folderId, folderName)
            }
        }
    }

    fun resetPrintDriveFolder() {
        viewModelScope.launch {
            if (settingsRepository.storageBackendMode.first() == StorageBackendMode.LOCAL_PC) {
                settingsRepository.clearPcPrintFolder()
            } else {
                settingsRepository.clearPrintDriveFolder()
            }
        }
    }

    fun updateImageFormat(format: String) {
        val normalized = format.trim().uppercase()
        _imageFormatOverride.value = normalized
        val seq = imageFormatWriteSeq.incrementAndGet()
        viewModelScope.launch {
            settingsRepository.setImageFormat(normalized)
            val currentPortal = activePortalId.value
            val currentRuleId = activePortalRuleId.value
            if (currentPortal != null && currentRuleId != null) {
                val activeRule = portalProfiles.value
                    .find { it.id == currentPortal }
                    ?.rules
                    ?.find { it.id == currentRuleId }
                val conflictsWithRule = activeRule != null && (
                    (activeRule.format == PortalRuleFormat.PDF && normalized != "PDF") ||
                        (activeRule.format == PortalRuleFormat.JPEG && normalized != "JPEG")
                    )
                if (conflictsWithRule) {
                    settingsRepository.setActivePortalSelection(currentPortal, null)
                }
            }
            if (imageFormatWriteSeq.get() == seq) {
                _imageFormatOverride.value = null
            }
        }
    }

    fun updateCompressionCodec(codec: String) {
        viewModelScope.launch {
            settingsRepository.setCompressionCodec(codec)
        }
    }

    fun updateAutoEnhanceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoEnhanceEnabled(enabled)
        }
    }

    fun updateUseA4Format(use: Boolean) {
        viewModelScope.launch {
            settingsRepository.setUseA4Format(use)
        }
    }

    fun updateEnableAiAnalysis(enable: Boolean) {
        viewModelScope.launch {
            settingsRepository.setEnableAiAnalysis(enable)
        }
    }

    fun updateShowConfirmation(show: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowConfirmation(show)
        }
    }

    fun updateStorageLimitMb(limitMb: Int) {
        viewModelScope.launch {
            settingsRepository.setStorageLimitMb(limitMb)
        }
    }

    fun updateBatchPagesPerDoc(pages: Int) {
        viewModelScope.launch {
            settingsRepository.setBatchPagesPerDoc(pages)
        }
    }

    private var lastBatchScannedUris: List<Uri> = emptyList()

    fun regroupBatch(pagesPerDoc: Int) {
        if (lastBatchScannedUris.isEmpty()) return
        val chunkSize = pagesPerDoc.coerceAtLeast(1)
        val groupedUris = lastBatchScannedUris.chunked(chunkSize).map { chunk ->
            BatchGroup(uris = chunk, isIdCard = false)
        }
        _batchVerificationGroups.value = groupedUris
    }

    private val _isUpdatingPendingLayout = MutableStateFlow(false)
    val isUpdatingPendingLayout: StateFlow<Boolean> = _isUpdatingPendingLayout.asStateFlow()
    private val pendingLayoutSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private var pendingLayoutJob: kotlinx.coroutines.Job? = null

    private fun cancelPendingLayoutJob() {
        pendingLayoutSeq.incrementAndGet()
        pendingLayoutJob?.cancel()
        pendingLayoutJob = null
        _isUpdatingPendingLayout.value = false
    }

    fun updatePreferredMultiPageLayout(mode: MultiPageLayoutMode) {
        _preferredLayoutOverride.value = mode
        val seq = preferredLayoutWriteSeq.incrementAndGet()
        viewModelScope.launch {
            settingsRepository.setPreferredMultiPageLayout(mode)
            if (preferredLayoutWriteSeq.get() == seq) {
                _preferredLayoutOverride.value = null
            }
        }
    }

    fun updatePendingDocumentLayout(
        newMode: MultiPageLayoutMode,
        customTargetSizeKb: Int? = null,
        forceRefreshForKb: Boolean = false
    ) {
        val pending = _pendingDocuments.value.firstOrNull() ?: return
        val pages = pending.pageFiles
        if (pages.isNullOrEmpty()) return
        val isSinglePage = pages.size == 1
        val previewTargetKb = (customTargetSizeKb ?: targetSizeKb.value)
            .coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
        val activeCodec = compressionCodec.value

        if (!forceRefreshForKb &&
            (isSinglePage || pending.layoutMode == newMode) &&
            pending.previewTargetSizeKb == previewTargetKb &&
            pending.previewCodec.equals(activeCodec, ignoreCase = true)
        ) {
            return
        }

        if (!isSinglePage && pending.layoutMode != newMode) {
            updatePreferredMultiPageLayout(newMode)
        }

        cancelPendingLayoutJob()
        val mySeq = pendingLayoutSeq.incrementAndGet()
        val targetQueueId = pending.queueId

        _isUpdatingPendingLayout.value = true
        pendingLayoutJob = viewModelScope.launch {
            var tempCombined: File? = null
            var compressed: File? = null
            var committed = false
            try {
                val sourceFile: File = if (isSinglePage) {
                    pages.first()
                } else {
                    val pagePaths = pages.map { it.absolutePath }
                    tempCombined = File(context.cacheDir, "combined_relayout_${java.util.UUID.randomUUID()}.jpeg")
                    ImageProcessor.combineWithLayout(
                        paths = pagePaths,
                        outputFile = tempCombined,
                        layoutMode = newMode,
                        isAutoA4IdSheet = pending.isAutoA4IdSheet
                    ) ?: return@launch
                }

                compressed = ImageProcessor.compressImage(
                    sourceFile,
                    previewTargetKb,
                    activeCodec,
                    autoEnhance = autoEnhanceEnabled.value
                )
                if (!isSinglePage) {
                    try { sourceFile.delete() } catch (_: Exception) {}
                }

                if (pendingLayoutSeq.get() != mySeq) return@launch

                var oldPreview: File? = null
                var updated = false
                _pendingDocuments.update { list ->
                    list.map { item ->
                        if (item.queueId == targetQueueId) {
                            oldPreview = item.compressedFile
                            updated = true
                            item.copy(
                                compressedFile = compressed!!,
                                layoutMode = newMode,
                                previewTargetSizeKb = previewTargetKb,
                                previewCodec = activeCodec
                            )
                        } else {
                            item
                        }
                    }
                }
                if (updated) {
                    committed = true
                    if (oldPreview != null && oldPreview!!.absolutePath != compressed!!.absolutePath) {
                        try { oldPreview!!.delete() } catch (_: Exception) {}
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                e.printStackTrace()
                if (pendingLayoutSeq.get() == mySeq) {
                    postStatusMessage("Could not update layout: ${e.localizedMessage ?: "error"}", StatusBannerTone.ERROR)
                }
            } finally {
                try { tempCombined?.delete() } catch (_: Exception) {}
                if (!committed && compressed != null) {
                    try { compressed!!.delete() } catch (_: Exception) {}
                }
                if (pendingLayoutSeq.get() == mySeq) {
                    _isUpdatingPendingLayout.value = false
                    pendingLayoutJob = null
                }
            }
        }
    }

    fun cancelPendingDocument(format: UploadFormat? = null) {
        cancelPendingLayoutJob()
        val pending = _pendingDocuments.value.firstOrNull() ?: return
        try { pending.compressedFile.delete() } catch (e: Exception) {}
        pending.pageFiles?.forEach { file ->
            try { file.delete() } catch (e: Exception) {}
        }
        _pendingDocuments.update { it.drop(1) }
        _activeQueue.update { it.map { item ->
            if (item.id == pending.queueId) {
                item.copy(
                    format = format ?: item.format,
                    status = "Cancelled",
                    phase = QueueItemPhase.CANCELLED
                )
            } else item
        } }
        clearStatusMessage()
    }

    fun setGoogleEmail(email: String?) {
        viewModelScope.launch {
            settingsRepository.setGoogleEmail(email)
            if (email == null) {
                synchronized(autoRetryLock) {
                    autoRetryJob?.cancel()
                }
                DriveAutoSyncScheduler.cancelPendingSync(context)
                autoRetryAttemptCount.set(0)
                _autoRetrySyncState.value = AutoRetrySyncState.Idle
                currentSessionToken = null
                // reset folder settings
                settingsRepository.setDriveFolder("root", "My Drive")
                _folderBrowserState.value = DriveFolderBrowserState()
                _driveFilesUiState.value = DriveFilesUiState.Idle
            } else {
                autoRetryAttemptCount.set(0)
                scheduleAutoRetryPendingUploads(reason = "google_email_set", immediate = true)
            }
        }
    }

    fun fetchSubfolders(context: Context, folderId: String = _folderBrowserState.value.currentFolderId) {
        viewModelScope.launch {
            val mode = settingsRepository.storageBackendMode.first()
            if (mode == StorageBackendMode.LOCAL_PC) {
                val pcConfig = settingsRepository.localPcConfig.first()
                val creds = LocalPcSecureStorage.loadCredentials(context)
                if (!pcConfig.isConfiguredAndPaired || creds == null) {
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.Error("Pair your Local PC Server first to browse PC folders."))
                    }
                    return@launch
                }
                _folderBrowserState.update { it.copy(asyncState = FolderBrowserAsyncState.Loading) }
                try {
                    val list = withPcAutoReconnect(pcConfig) { cfg ->
                        LocalPcDriveClient.listFolders(cfg, creds, folderId)
                    }
                    _folderBrowserState.update {
                        it.copy(
                            subfolders = list,
                            asyncState = FolderBrowserAsyncState.Loaded
                        )
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.Error(e.localizedMessage ?: e.message ?: "Failed to load PC folders"))
                    }
                }
                return@launch
            }

            val email = googleEmail.value ?: return@launch
            _folderBrowserState.update { it.copy(asyncState = FolderBrowserAsyncState.Loading) }
            var obtainedToken: String? = null
            try {
                obtainedToken = getAccessToken(context, email)
                if (obtainedToken != null) {
                    val list = GoogleDriveClient.listFolders(obtainedToken, folderId)
                    _folderBrowserState.update {
                        it.copy(
                            subfolders = list,
                            asyncState = FolderBrowserAsyncState.Loaded
                        )
                    }
                } else {
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.Error("Failed to retrieve access token"))
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _folderBrowserState.update {
                    it.copy(asyncState = FolderBrowserAsyncState.Error(e.localizedMessage ?: e.message ?: "Failed to load folders"))
                }
                obtainedToken?.let { invalidateCachedToken(context, it) }
            }
        }
    }

    fun navigateToFolder(context: Context, id: String, name: String) {
        viewModelScope.launch {
            val mode = settingsRepository.storageBackendMode.first()
            if (mode == StorageBackendMode.LOCAL_PC) {
                val pcConfig = settingsRepository.localPcConfig.first()
                val creds = LocalPcSecureStorage.loadCredentials(context)
                if (!pcConfig.isConfiguredAndPaired || creds == null) return@launch
                _folderBrowserState.update { it.copy(asyncState = FolderBrowserAsyncState.Loading) }
                try {
                    val list = withPcAutoReconnect(pcConfig) { cfg ->
                        LocalPcDriveClient.listFolders(cfg, creds, id)
                    }
                    _folderBrowserState.update { current ->
                        val updatedStack = current.pathStack + GoogleDriveFolder(id, name)
                        current.copy(
                            pathStack = updatedStack,
                            subfolders = list,
                            asyncState = FolderBrowserAsyncState.Loaded
                        )
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.Error(e.localizedMessage ?: e.message ?: "Failed to open PC folder"))
                    }
                }
                return@launch
            }

            val email = googleEmail.value ?: return@launch
            _folderBrowserState.update { it.copy(asyncState = FolderBrowserAsyncState.Loading) }
            var obtainedToken: String? = null
            try {
                obtainedToken = getAccessToken(context, email)
                if (obtainedToken != null) {
                    val list = GoogleDriveClient.listFolders(obtainedToken, id)
                    _folderBrowserState.update { current ->
                        val updatedStack = current.pathStack + GoogleDriveFolder(id, name)
                        current.copy(
                            pathStack = updatedStack,
                            subfolders = list,
                            asyncState = FolderBrowserAsyncState.Loaded
                        )
                    }
                } else {
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.Error("Failed to retrieve access token"))
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _folderBrowserState.update {
                    it.copy(asyncState = FolderBrowserAsyncState.Error(e.localizedMessage ?: e.message ?: "Failed to open folder"))
                }
                obtainedToken?.let { invalidateCachedToken(context, it) }
            }
        }
    }

    fun navigateUp(context: Context) {
        viewModelScope.launch {
            if (_folderBrowserState.value.pathStack.size <= 1) return@launch
            val mode = settingsRepository.storageBackendMode.first()
            if (mode == StorageBackendMode.LOCAL_PC) {
                val pcConfig = settingsRepository.localPcConfig.first()
                val creds = LocalPcSecureStorage.loadCredentials(context)
                if (!pcConfig.isConfiguredAndPaired || creds == null) return@launch
                _folderBrowserState.update { it.copy(asyncState = FolderBrowserAsyncState.Loading) }
                try {
                    val currentStack = _folderBrowserState.value.pathStack
                    if (currentStack.size > 1) {
                        val updatedStack = currentStack.dropLast(1)
                        val parent = updatedStack.last()
                        val list = withPcAutoReconnect(pcConfig) { cfg ->
                            LocalPcDriveClient.listFolders(cfg, creds, parent.id)
                        }
                        _folderBrowserState.update {
                            it.copy(
                                pathStack = updatedStack,
                                subfolders = list,
                                asyncState = FolderBrowserAsyncState.Loaded
                            )
                        }
                    } else {
                        _folderBrowserState.update { it.copy(asyncState = FolderBrowserAsyncState.Loaded) }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.Error(e.localizedMessage ?: e.message ?: "Failed to navigate up"))
                    }
                }
                return@launch
            }

            val email = googleEmail.value ?: return@launch
            _folderBrowserState.update { it.copy(asyncState = FolderBrowserAsyncState.Loading) }
            var obtainedToken: String? = null
            try {
                obtainedToken = getAccessToken(context, email)
                if (obtainedToken != null) {
                    val currentStack = _folderBrowserState.value.pathStack
                    if (currentStack.size > 1) {
                        val updatedStack = currentStack.dropLast(1)
                        val parent = updatedStack.last()
                        val list = GoogleDriveClient.listFolders(obtainedToken, parent.id)
                        _folderBrowserState.update {
                            it.copy(
                                pathStack = updatedStack,
                                subfolders = list,
                                asyncState = FolderBrowserAsyncState.Loaded
                            )
                        }
                    } else {
                        _folderBrowserState.update { it.copy(asyncState = FolderBrowserAsyncState.Loaded) }
                    }
                } else {
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.Error("Failed to retrieve access token"))
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _folderBrowserState.update {
                    it.copy(asyncState = FolderBrowserAsyncState.Error(e.localizedMessage ?: e.message ?: "Failed to navigate up"))
                }
                obtainedToken?.let { invalidateCachedToken(context, it) }
            }
        }
    }

    fun createNewSubfolder(context: Context, name: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val mode = settingsRepository.storageBackendMode.first()
            if (mode == StorageBackendMode.LOCAL_PC) {
                val pcConfig = settingsRepository.localPcConfig.first()
                val creds = LocalPcSecureStorage.loadCredentials(context)
                if (!pcConfig.isConfiguredAndPaired || creds == null) {
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.Error("Please pair your Local PC Server first."))
                    }
                    onResult(false)
                    return@launch
                }
                _folderBrowserState.update { it.copy(asyncState = FolderBrowserAsyncState.Loading) }
                try {
                    val targetParentId = _folderBrowserState.value.currentFolderId
                    var activePcCfg = pcConfig
                    val newId = withPcAutoReconnect(activePcCfg, { activePcCfg = it }) { cfg ->
                        LocalPcDriveClient.getOrCreateFolder(cfg, creds, name, targetParentId)
                    }
                    if (newId != null) {
                        val list = LocalPcDriveClient.listFolders(activePcCfg, creds, targetParentId)
                        _folderBrowserState.update {
                            it.copy(
                                subfolders = list,
                                asyncState = FolderBrowserAsyncState.Loaded
                            )
                        }
                        onResult(true)
                    } else {
                        _folderBrowserState.update {
                            it.copy(asyncState = FolderBrowserAsyncState.Error("Failed to create folder on PC"))
                        }
                        onResult(false)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.Error(e.localizedMessage ?: e.message ?: "Failed to create PC folder"))
                    }
                    onResult(false)
                }
                return@launch
            }

            val email = googleEmail.value
            if (email.isNullOrBlank()) {
                _folderBrowserState.update {
                    it.copy(asyncState = FolderBrowserAsyncState.Error("Please sign in to Google Drive first."))
                }
                onResult(false)
                return@launch
            }
            _folderBrowserState.update { it.copy(asyncState = FolderBrowserAsyncState.Loading) }
            var obtainedToken: String? = null
            try {
                obtainedToken = getAccessToken(context, email)
                val targetParentId = _folderBrowserState.value.currentFolderId
                if (obtainedToken != null) {
                    val newId = GoogleDriveClient.getOrCreateFolder(obtainedToken, name, targetParentId)
                    if (newId != null) {
                        val list = GoogleDriveClient.listFolders(obtainedToken, targetParentId)
                        _folderBrowserState.update {
                            it.copy(
                                subfolders = list,
                                asyncState = FolderBrowserAsyncState.Loaded
                            )
                        }
                        onResult(true)
                    } else {
                        _folderBrowserState.update {
                            it.copy(asyncState = FolderBrowserAsyncState.Error("Failed to create folder on Google Drive"))
                        }
                        onResult(false)
                    }
                } else {
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.Error("Failed to retrieve access token"))
                    }
                    onResult(false)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _folderBrowserState.update {
                    it.copy(asyncState = FolderBrowserAsyncState.Error(e.localizedMessage ?: e.message ?: "Failed to create folder"))
                }
                obtainedToken?.let { invalidateCachedToken(context, it) }
                onResult(false)
            }
        }
    }

    fun selectCurrentAsDestination() {
        val current = _folderBrowserState.value
        viewModelScope.launch {
            if (settingsRepository.storageBackendMode.first() == StorageBackendMode.LOCAL_PC) {
                settingsRepository.setPcFolder(current.currentFolderId, current.currentFolderName)
            } else {
                settingsRepository.setDriveFolder(current.currentFolderId, current.currentFolderName)
            }
        }
    }

    // Resolves standard authorization token asynchronously (or tests Local PC LAN connection)
    fun testDriveApi(context: Context, email: String?) {
        viewModelScope.launch {
            val mode = settingsRepository.storageBackendMode.first()
            if (mode == StorageBackendMode.LOCAL_PC) {
                val pcConfig = settingsRepository.localPcConfig.first()
                val creds = LocalPcSecureStorage.loadCredentials(context)
                if (!pcConfig.isConfiguredAndPaired || creds == null) {
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.DiagnosticNotice("No Local PC Server paired yet.", isSuccess = false))
                    }
                    return@launch
                }
                _folderBrowserState.update { it.copy(asyncState = FolderBrowserAsyncState.Loading) }
                try {
                    var activePcCfg = pcConfig
                    val health = withPcAutoReconnect(activePcCfg, { activePcCfg = it }) { cfg ->
                        LocalPcDriveClient.verifyAuthenticatedSession(cfg, creds)
                    }
                    val folders = LocalPcDriveClient.listFolders(activePcCfg, creds, LocalPcServerSpec.ROOT_FOLDER_ID)
                    val freeInfo = if (health.freeSpaceBytes > 0L) " • Free: ${LocalPcServerSpec.formatByteSize(health.freeSpaceBytes)}" else ""
                    _folderBrowserState.update {
                        it.copy(
                            asyncState = FolderBrowserAsyncState.DiagnosticNotice(
                                "SUCCESS! Connected to ${health.serverName} (${health.rootLabel}). Found ${folders.size} root folders$freeInfo.",
                                isSuccess = true
                            )
                        )
                    }
                } catch (e: Exception) {
                    _folderBrowserState.update {
                        it.copy(
                            asyncState = FolderBrowserAsyncState.DiagnosticNotice(
                                "PC Server Test Failed: ${e.localizedMessage ?: e.message}",
                                isSuccess = false
                            )
                        )
                    }
                }
                return@launch
            }

            if (email == null) {
                _folderBrowserState.update {
                    it.copy(asyncState = FolderBrowserAsyncState.DiagnosticNotice("No Google account selected.", isSuccess = false))
                }
                return@launch
            }
            _folderBrowserState.update {
                it.copy(asyncState = FolderBrowserAsyncState.Loading)
            }
            var token: String? = null
            try {
                token = getAccessToken(context, email)
                if (token == null) {
                    _folderBrowserState.update {
                        it.copy(asyncState = FolderBrowserAsyncState.DiagnosticNotice("Failed to fetch token, but no exception was thrown (returned null).", isSuccess = false))
                    }
                    return@launch
                }

                val folders = GoogleDriveClient.listFolders(token, "root")
                _folderBrowserState.update {
                    it.copy(asyncState = FolderBrowserAsyncState.DiagnosticNotice("SUCCESS! Found ${folders.size} root folders. Token length: ${token.length}", isSuccess = true))
                }
            } catch (e: Exception) {
                e.printStackTrace()
                _folderBrowserState.update {
                    it.copy(asyncState = FolderBrowserAsyncState.DiagnosticNotice("Test Failed!\nException Layer 1:\n=== ${e.javaClass.simpleName}: ${e.message}\nCause:\n=== ${e.cause?.javaClass?.simpleName}: ${e.cause?.message}", isSuccess = false))
                }
                token?.let { invalidateCachedToken(context, it) }
            }
        }
    }

    suspend fun getAccessToken(context: Context, email: String): String? {
        return withContext(Dispatchers.IO) {
            try {
                val scope = "oauth2:https://www.googleapis.com/auth/drive"
                com.google.android.gms.auth.GoogleAuthUtil.getToken(context, email, scope)
            } catch (e: com.google.android.gms.auth.UserRecoverableAuthException) {
                e.printStackTrace()
                _recoveryIntent.value = e.intent
                null
            } catch (e: Exception) {
                e.printStackTrace()
                throw e
            }
        }
    }

    fun invalidateCachedToken(context: Context, token: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                try {
                    com.google.android.gms.auth.GoogleAuthUtil.clearToken(context, token)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    fun processBatchScannedImages(imageUris: List<Uri>, customPagesPerDoc: Int? = null) {
        if (imageUris.isEmpty()) return
        lastBatchScannedUris = imageUris

        viewModelScope.launch {
            postProcessing("Processing batch...")

            try {
                val chunkSize = (customPagesPerDoc ?: batchPagesPerDoc.value).coerceAtLeast(1)
                val groupedUris = imageUris.chunked(chunkSize).map { chunk ->
                    BatchGroup(uris = chunk, isIdCard = false)
                }

                clearStatusMessage()

                if (showConfirmation.value) {
                    _batchVerificationGroups.value = groupedUris
                } else {
                    for (group in groupedUris) {
                        processMultiScannedImagesInternal(group.uris)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                postStatusMessage("Batch processing failed: ${e.message}", StatusBannerTone.ERROR)
            }
        }
    }

    fun dismissBatchVerification() {
        _batchVerificationGroups.value = null
    }

    fun confirmBatchVerification(groups: List<BatchGroup>) {
        _batchVerificationGroups.value = null
        viewModelScope.launch {
            for (group in groups) {
                processMultiScannedImagesInternal(group.uris)
            }
        }
    }

    fun updateBatchGroups(newGroups: List<BatchGroup>) {
        _batchVerificationGroups.value = newGroups
    }

    fun processMultiScannedImages(
        imageUris: List<Uri>,
        overrideFormat: UploadFormat? = null,
        layoutMode: MultiPageLayoutMode = MultiPageLayoutMode.AUTO
    ) {
        if (imageUris.isEmpty()) return
        viewModelScope.launch {
            processMultiScannedImagesInternal(imageUris, overrideFormat, layoutMode)
        }
    }

    private suspend fun processMultiScannedImagesInternal(
        imageUris: List<Uri>,
        overrideFormat: UploadFormat? = null,
        layoutMode: MultiPageLayoutMode = MultiPageLayoutMode.AUTO
    ) {
        if (imageUris.isEmpty()) return
        postProcessing("Copying page images...")
        val queueId = java.util.UUID.randomUUID().toString()
        val resolvedFormatSetting = _imageFormatOverride.value ?: settingsRepository.imageFormat.first()
        val format = overrideFormat ?: when (resolvedFormatSetting.trim().uppercase()) {
            "PDF" -> UploadFormat.PDF
            "BOTH" -> UploadFormat.BOTH
            else -> UploadFormat.JPEG
        }
            
            val initialItem = QueueItem(
                id = queueId,
                personName = "New Multi-Scan",
                documentType = "Document",
                format = format,
                status = "Processing multi-scan pages...",
                phase = QueueItemPhase.PROCESSING
            )
            _activeQueue.update { it + initialItem }

            var pageFiles: List<File> = emptyList()
            var handedOffToUploadOrPending = false
            var combinedFile: File? = null
            try {
                postProcessing("Copying page images...")
                updateQueueStatus(queueId, "Copying page images...", QueueItemPhase.PROCESSING)
                pageFiles = imageUris.mapIndexed { index, uri ->
                    val file = File(context.cacheDir, "multi_page_${java.util.UUID.randomUUID()}_$index.jpeg")
                    ImageProcessor.fixImageOrientation(context, uri, file)
                }

                postProcessing("Analyzing pages with AI...")
                updateQueueStatus(queueId, "Analyzing pages...", QueueItemPhase.PROCESSING)
                val firstPageFile = pageFiles.first()
                var personName = "Unknown"
                var documentType = "Document"

                if (enableAiAnalysis.value) {
                    try {
                        val base64Image = encodeFileToBase64(firstPageFile)
                        val analysis = analyzeDocumentWithNvidia(base64Image)
                        if (analysis != null) {
                            val aiName = sanitizePersonName(analysis.personName)
                            val aiType = sanitizeDocumentType(analysis.documentType, "")
                            if (!aiName.equals("Unknown", ignoreCase = true)) {
                                personName = aiName
                            }
                            if (!aiType.equals("Document", ignoreCase = true)) {
                                documentType = aiType
                            }
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                    // Seamless on-device ML Kit OCR fallback whenever AI missed either person name or category
                    if (personName.equals("Unknown", ignoreCase = true) || documentType.equals("Document", ignoreCase = true)) {
                        try {
                            val localAnalysis = analyzeDocumentLocally(firstPageFile)
                            val localName = sanitizePersonName(localAnalysis.personName)
                            val localType = sanitizeDocumentType(localAnalysis.documentType)
                            if (personName.equals("Unknown", ignoreCase = true) && !localName.equals("Unknown", ignoreCase = true)) {
                                personName = localName
                            }
                            if (documentType.equals("Document", ignoreCase = true) && !localType.equals("Document", ignoreCase = true)) {
                                documentType = localType
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                } else {
                    try {
                        val localAnalysis = analyzeDocumentLocally(firstPageFile)
                        personName = sanitizePersonName(localAnalysis.personName)
                        documentType = sanitizeDocumentType(localAnalysis.documentType)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }

                // If 2+ pages were scanned and Page 1 missed personName or documentType (e.g. Back side scanned first),
                // inspect Page 2 locally as well and reuse that result for the ID-card check below.
                var secondPageAnalysis: DocumentAnalysisResult? = null
                if (pageFiles.size >= 2 && (personName.equals("Unknown", ignoreCase = true) || documentType.equals("Document", ignoreCase = true))) {
                    try {
                        val p2 = analyzeDocumentLocally(pageFiles[1])
                        secondPageAnalysis = p2
                        val p2Name = sanitizePersonName(p2.personName)
                        val p2Type = sanitizeDocumentType(p2.documentType)
                        if (personName.equals("Unknown", ignoreCase = true) && !p2Name.equals("Unknown", ignoreCase = true)) {
                            personName = p2Name
                        }
                        if (documentType.equals("Document", ignoreCase = true) && !p2Type.equals("Document", ignoreCase = true)) {
                            documentType = p2Type
                        }
                    } catch (_: Exception) {}
                }

                _activeQueue.update { it.map { item ->
                    if (item.id == queueId) item.copy(personName = personName, documentType = documentType) else item
                } }

                val pagePaths = pageFiles.map { it.absolutePath }
                var isId = imageUris.size == 2 &&
                    useA4Format.value &&
                    LocalDocumentOcrParser.isCompactIdCardType(documentType) &&
                    ImageProcessor.canPairFitOnSingleA4IdSheet(pagePaths)

                // Extra smart check when 2 pages were scanned via "Add Page":
                // If Page 2 is a full-page certificate/bill/letter or a DIFFERENT specific ID card than Page 1
                // (e.g. Page 1 = Birth Certificate / Aadhaar Card and Page 2 = PAN Card),
                // they are 2 separate documents, NOT Front+Back of the same card -> use 2-page PDF!
                if (isId && pageFiles.size == 2) {
                    try {
                        val p2 = secondPageAnalysis ?: analyzeDocumentLocally(pageFiles[1])
                        val secondDocType = sanitizeDocumentType(p2.documentType)
                        if (!LocalDocumentOcrParser.isCompactIdCardType(secondDocType)) {
                            isId = false
                        } else if (documentType != "Document" && secondDocType != "Document" && documentType != secondDocType) {
                            // E.g. Page 1 is Voter ID and Page 2 is PAN Card (2 distinct cards)
                            isId = false
                        }
                    } catch (_: Exception) {}
                }

                postProcessing("Creating preview image...")
                updateQueueStatus(queueId, "Creating preview image...", QueueItemPhase.PROCESSING)
                val targetCombined = File(context.cacheDir, "combined_multi_${java.util.UUID.randomUUID()}.jpeg")
                combinedFile = targetCombined
                val resultFile = ImageProcessor.combineWithLayout(
                    paths = pagePaths,
                    outputFile = targetCombined,
                    layoutMode = layoutMode,
                    isAutoA4IdSheet = isId
                )

                if (resultFile == null) {
                    postStatusMessage("Failed to combine images", StatusBannerTone.ERROR)
                    updateQueueStatus(queueId, "Failed: Combined empty", QueueItemPhase.FAILED)
                    return
                }

                val targetKb = targetSizeKb.value
                postProcessing("Compressing preview...")
                updateQueueStatus(queueId, "Compressing preview...", QueueItemPhase.PROCESSING)
                val compressedPreviewFile = ImageProcessor.compressImage(resultFile, targetKb, compressionCodec.value, autoEnhance = autoEnhanceEnabled.value)

                try { resultFile.delete() } catch (_: Exception) {}

                // Respect the user's selected upload format (e.g., JPEG stays JPEG even for stacked multi-page scans).
                val effectiveFormat = format

                _activeQueue.update { it.map { item ->
                    if (item.id == queueId) item.copy(format = effectiveFormat) else item
                } }

                val useSingleComposedSheetPdf = MultiPageLayoutSpec.isSingleComposedSheetPdf(layoutMode, isId)

                handedOffToUploadOrPending = true
                if (showConfirmation.value) {
                    postStatusMessage("Multi-scan complete. Please confirm.", StatusBannerTone.SUCCESS)
                    updateQueueStatus(queueId, "Awaiting Confirmation", QueueItemPhase.AWAITING_CONFIRMATION)
                    val item = PendingDocument(
                        queueId = queueId,
                        compressedFile = compressedPreviewFile,
                        initialPersonName = personName,
                        initialDocumentType = documentType,
                        // Keep pageFiles alive while confirming so users can live-switch layouts in the dialog
                        pageFiles = pageFiles,
                        initialFormat = effectiveFormat,
                        layoutMode = layoutMode,
                        isAutoA4IdSheet = isId,
                        previewTargetSizeKb = targetKb,
                        previewCodec = compressionCodec.value
                    )
                    _pendingDocuments.update { it + item }
                } else {
                    if (useSingleComposedSheetPdf) {
                        pageFiles.forEach { file ->
                            try { file.delete() } catch (_: Exception) {}
                        }
                    }
                    clearStatusMessage()
                    updateQueueStatus(queueId, "Saving automatically...", QueueItemPhase.PROCESSING)

                    val autoPersonName = if (personName.isBlank() || personName.equals("Unknown", ignoreCase = true)) {
                        "Client_${System.currentTimeMillis() % 100000}"
                    } else {
                        personName
                    }
                    viewModelScope.launch {
                        executeBackgroundUpload(
                            context,
                            queueId,
                            compressedPreviewFile,
                            autoPersonName,
                            documentType,
                            effectiveFormat,
                            pageFiles = if (!useSingleComposedSheetPdf) pageFiles else null,
                            customTargetSizeKb = targetKb,
                            skipImageRecompress = pageFiles.size >= 2
                        )
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                t.printStackTrace()
                postStatusMessage("Failed: ${t.localizedMessage ?: t.message ?: "Scan error"}", StatusBannerTone.ERROR)
                updateQueueStatus(queueId, "Failed: ${t.localizedMessage ?: t.message ?: "Scan error"}", QueueItemPhase.FAILED)
            } finally {
                if (!handedOffToUploadOrPending) {
                    try { combinedFile?.delete() } catch (_: Exception) {}
                    pageFiles.forEach { file ->
                        try { file.delete() } catch (_: Exception) {}
                    }
                }
            }
        }

    fun updateAndUploadDocument(
        context: Context,
        docId: Int,
        personName: String,
        documentType: String,
        format: UploadFormat,
        newPageUris: List<Uri>? = null,
        layoutMode: MultiPageLayoutMode = MultiPageLayoutMode.AUTO
    ) {
        viewModelScope.launch {
            postProcessing("Updating document...")
            val queueId = java.util.UUID.randomUUID().toString()
            
            val initialItem = QueueItem(
                id = queueId,
                personName = personName,
                documentType = documentType,
                format = format,
                status = "Updating document...",
                phase = QueueItemPhase.PROCESSING,
                docId = docId
            )
            _activeQueue.update { it + initialItem }

            try {
                val existingDoc = database.documentDao().getAllDocuments().first().find { it.id == docId }
                if (existingDoc == null) {
                    postStatusMessage("Error: Document not found in database.", StatusBannerTone.ERROR)
                    updateQueueStatus(queueId, "Failed: Not found", QueueItemPhase.FAILED)
                    return@launch
                }

                val checkedPersonName = personName.trim().ifEmpty { "Client_${System.currentTimeMillis() % 100000}" }
                val checkedDocumentType = documentType.trim().ifEmpty { "Document" }

                val oldFileName = existingDoc.fileName
                val oldBase = oldFileName.substringBeforeLast(".")
                val existingSuffix = oldBase.substringAfterLast("_", "").takeIf { it.length == 4 && it.all { c -> c.isLetterOrDigit() } }
                    ?: java.util.UUID.randomUUID().toString().take(4)

                val useNameFirst = settingsRepository.nameBeforeType.first()
                val newBaseName = LocalDocumentOcrParser.buildLocalFileNameBase(
                    personName = checkedPersonName,
                    documentType = checkedDocumentType,
                    nameBeforeType = useNameFirst,
                    uniqueSuffix = existingSuffix
                )

                val finalJpgName = "$newBaseName.jpeg"
                val finalPdfName = "$newBaseName.pdf"
                val dbFileName = if (format == UploadFormat.PDF || format == UploadFormat.BOTH) finalPdfName else finalJpgName

                val targetLocalJpg = File(context.filesDir, finalJpgName)
                val targetLocalPdf = File(context.filesDir, finalPdfName)
                var sourceFileForUpload = File(existingDoc.localFilePath)
                var tempPageFiles: List<File>? = null
                var isId = false

                if (newPageUris != null && newPageUris.isNotEmpty()) {
                    postProcessing("Processing new page scans...")
                    updateQueueStatus(queueId, "Processing new scans...", QueueItemPhase.PROCESSING)
                    
                    tempPageFiles = newPageUris.mapIndexed { index, uri ->
                        val file = File(context.cacheDir, "edit_page_${java.util.UUID.randomUUID()}_$index.jpeg")
                        ImageProcessor.fixImageOrientation(context, uri, file)
                    }

                    val combinedFile = File(context.cacheDir, "edit_combined_${java.util.UUID.randomUUID()}.jpeg")
                    // A4 Sheet Canvas: strictly for 2 compact ID card pages (Front + Back) when the A4 toggle is enabled
                    // AND both images fit on a single A4 sheet without portrait overflow or clipping.
                    val editPagePaths = tempPageFiles.map { it.absolutePath }
                    isId = newPageUris.size == 2 &&
                        useA4Format.value &&
                        LocalDocumentOcrParser.isCompactIdCardType(checkedDocumentType) &&
                        ImageProcessor.canPairFitOnSingleA4IdSheet(editPagePaths)

                    if (isId && tempPageFiles.size == 2) {
                        try {
                            val firstType = sanitizeDocumentType(analyzeDocumentLocally(tempPageFiles[0]).documentType)
                            val secondType = sanitizeDocumentType(analyzeDocumentLocally(tempPageFiles[1]).documentType)
                            if (!LocalDocumentOcrParser.isCompactIdCardType(firstType) || !LocalDocumentOcrParser.isCompactIdCardType(secondType)) {
                                isId = false
                            } else if (firstType != "Document" && secondType != "Document" && firstType != secondType) {
                                isId = false
                            }
                        } catch (_: Exception) {}
                    }

                    val resultFile = ImageProcessor.combineWithLayout(
                        paths = editPagePaths,
                        outputFile = combinedFile,
                        layoutMode = layoutMode,
                        isAutoA4IdSheet = isId
                    )
                    if (resultFile == null) {
                        tempPageFiles.forEach { try { it.delete() } catch (_: Exception) {} }
                        postStatusMessage("Failed to combine images.", StatusBannerTone.ERROR)
                        updateQueueStatus(queueId, "Failed: Combined empty", QueueItemPhase.FAILED)
                        return@launch
                    }

                    val useSingleSheetPdf = MultiPageLayoutSpec.isSingleComposedSheetPdf(layoutMode, isId)
                    if (useSingleSheetPdf) {
                        tempPageFiles.forEach { try { it.delete() } catch (_: Exception) {} }
                    }

                    val targetKb = targetSizeKb.value
                    val compressedFile = ImageProcessor.compressImage(resultFile, targetKb, compressionCodec.value, autoEnhance = autoEnhanceEnabled.value)
                    try { resultFile.delete() } catch (e: Exception) {}

                    // Always write the newly combined image file and clear any old PDF so executeBackgroundUpload generates a fresh PDF
                    compressedFile.copyTo(targetLocalJpg, overwrite = true)
                    try { compressedFile.delete() } catch (e: Exception) {}
                    if (targetLocalPdf.exists()) {
                        try { targetLocalPdf.delete() } catch (e: Exception) {}
                    }
                    sourceFileForUpload = targetLocalJpg
                }

                val updatedLocalPath = if (format == UploadFormat.PDF || format == UploadFormat.BOTH) {
                    targetLocalPdf.absolutePath
                } else {
                    targetLocalJpg.absolutePath
                }

                val updatedEntity = existingDoc.copy(
                    fileName = dbFileName,
                    personName = checkedPersonName,
                    documentType = checkedDocumentType,
                    localFilePath = if (File(updatedLocalPath).exists()) updatedLocalPath else sourceFileForUpload.absolutePath,
                    isUploaded = false,
                    timestamp = System.currentTimeMillis()
                )
                database.documentDao().updateDocument(updatedEntity)

                clearStatusMessage()
                updateQueueStatus(queueId, "Syncing changes...", QueueItemPhase.PROCESSING)

                val keepPagesForPdf = tempPageFiles != null &&
                    !MultiPageLayoutSpec.isSingleComposedSheetPdf(layoutMode, isId)
                viewModelScope.launch {
                    executeBackgroundUpload(
                        context = context,
                        queueId = queueId,
                        compressedFile = sourceFileForUpload,
                        checkedPersonName = checkedPersonName,
                        checkedDocumentType = checkedDocumentType,
                        format = format,
                        existingDocId = docId,
                        pageFiles = if (keepPagesForPdf) tempPageFiles else null,
                        previousFileName = oldFileName
                    )
                }

            } catch (e: Exception) {
                e.printStackTrace()
                postStatusMessage("Update failed: ${e.message}", StatusBannerTone.ERROR)
                updateQueueStatus(queueId, "Failed: ${e.message}", QueueItemPhase.FAILED)
            }
        }
    }

    fun processScannedImages(imageUris: List<Uri>, pdfUri: Uri? = null) {
        processMultiScannedImages(imageUris)
    }

    fun confirmAndUpload(
        context: Context,
        personName: String,
        documentType: String,
        format: UploadFormat,
        customTargetSizeKb: Int? = null
    ) {
        cancelPendingLayoutJob()
        val pending = _pendingDocuments.value.firstOrNull() ?: return
        _pendingDocuments.update { it.drop(1) }
        val queueId = pending.queueId
        
        val checkedPersonName = if (personName.trim().isEmpty()) {
            "Client_${System.currentTimeMillis() % 100000}"
        } else {
            personName.trim()
        }
        val checkedDocumentType = if (documentType.trim().isEmpty()) {
            "Document"
        } else {
            documentType.trim()
        }

        val activeTargetSize = (customTargetSizeKb ?: targetSizeKb.value)
            .coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)

        // Update queue item info, format & status
        _activeQueue.update { it.map { item ->
            if (item.id == queueId) item.copy(
                personName = checkedPersonName,
                documentType = checkedDocumentType,
                format = format,
                status = "Authorizing Google...",
                phase = QueueItemPhase.PROCESSING
            ) else item
        } }

        viewModelScope.launch {
            settingsRepository.recordRecentTargetSize(activeTargetSize)
            postProcessing("Requesting Google authorization...")
            
            val email = settingsRepository.googleEmail.first()
            val folderId = settingsRepository.driveFolderId.first()

            val useNameFirst = settingsRepository.nameBeforeType.first()
            val suffixId = java.util.UUID.randomUUID().toString().take(4)
            val finalNameBase = LocalDocumentOcrParser.buildLocalFileNameBase(
                personName = checkedPersonName,
                documentType = checkedDocumentType,
                nameBeforeType = useNameFirst,
                uniqueSuffix = suffixId
            )
            val finalJpgName = "${finalNameBase}.jpeg"
            val finalPdfName = "${finalNameBase}.pdf"
            val dbFileName = if (format == UploadFormat.PDF || format == UploadFormat.BOTH) finalPdfName else finalJpgName
            
            // Re-compress using active compressionCodec and autoEnhance when source is the raw single page
            val isFromRawSinglePage = pending.pageFiles != null && pending.pageFiles.size == 1 && pending.pageFiles.first().exists()
            val sourceImage = if (isFromRawSinglePage) {
                pending.pageFiles!!.first()
            } else {
                pending.compressedFile
            }

            val localCopy = File(context.filesDir, finalJpgName)
            try {
                val activeCodec = compressionCodec.value
                val canReusePreview = MultiPageLayoutSpec.shouldReuseCompressedPreview(
                    previewExists = pending.compressedFile.exists(),
                    previewLengthBytes = if (pending.compressedFile.exists()) pending.compressedFile.length() else 0L,
                    previewTargetSizeKb = pending.previewTargetSizeKb,
                    previewCodec = pending.previewCodec,
                    requestedTargetSizeKb = activeTargetSize,
                    requestedCodec = activeCodec,
                    isFromRawSinglePage = isFromRawSinglePage
                )
                if (canReusePreview) {
                    // Reuse the already-compressed confirmation preview directly to avoid double lossy compression.
                    pending.compressedFile.copyTo(localCopy, overwrite = true)
                } else if (sourceImage.exists()) {
                    val recompressed = ImageProcessor.compressImage(
                        file = sourceImage,
                        targetSizeKb = activeTargetSize,
                        format = activeCodec,
                        autoEnhance = if (isFromRawSinglePage) autoEnhanceEnabled.value else false
                    )
                    recompressed.copyTo(localCopy, overwrite = true)
                    try { recompressed.delete() } catch (e: Exception) {}
                } else if (pending.compressedFile.exists()) {
                    pending.compressedFile.copyTo(localCopy, overwrite = true)
                }

                if (format == UploadFormat.JPEG || format == UploadFormat.BOTH) {
                    if (localCopy.exists()) {
                        ImageProcessor.exportToPublicDocuments(context, localCopy, finalJpgName, "image/jpeg")
                    }
                }
            } catch (ecop: Exception) {
                ecop.printStackTrace()
                if (!localCopy.exists() && pending.compressedFile.exists()) {
                    try { pending.compressedFile.copyTo(localCopy, overwrite = true) } catch (e: Exception) {}
                }
            }

            // PDF preparation in filesDir (PERSISTENT - never deleted)
            val localPdf = File(context.filesDir, finalPdfName)
            if (format == UploadFormat.PDF || format == UploadFormat.BOTH) {
                try {
                    postProcessing("Generating and structuring PDF...")
                    updateQueueStatus(queueId, "Generating structured PDF...", QueueItemPhase.PROCESSING)
                    val useSingleSheetPdf = MultiPageLayoutSpec.isSingleComposedSheetPdf(
                        pending.layoutMode,
                        pending.isAutoA4IdSheet
                    )
                    if (!useSingleSheetPdf && pending.pageFiles != null && pending.pageFiles.isNotEmpty()) {
                        ImageProcessor.convertToMultiPagePdf(pending.pageFiles, localPdf, activeTargetSize, autoEnhance = autoEnhanceEnabled.value)
                    } else {
                        ImageProcessor.convertToPdf(localCopy, localPdf, activeTargetSize, autoEnhance = autoEnhanceEnabled.value)
                    }
                    if (localPdf.exists()) {
                        ImageProcessor.exportToPublicDocuments(context, localPdf, finalPdfName, "application/pdf")
                    }
                } catch (epdf: Exception) {
                    epdf.printStackTrace()
                }
            }

            val primaryLocalFile = if ((format == UploadFormat.PDF || format == UploadFormat.BOTH) && localPdf.exists()) localPdf else localCopy

            // Insert locally first with exact matching path
            var trackedInsertDocId: Int? = null
            val insertId = try {
                val newEntity = DocumentEntity(
                    fileName = dbFileName,
                    personName = checkedPersonName,
                    documentType = checkedDocumentType,
                    localFilePath = primaryLocalFile.absolutePath,
                    timestamp = System.currentTimeMillis(),
                    isUploaded = false,
                    drivePath = null
                )
                val id = database.documentDao().insertDocument(newEntity)
                if (id != -1L) {
                    incrementUserScannedCount()
                    val intId = id.toInt()
                    updateQueueDocId(queueId, intId)
                    inFlightDocIds.add(intId)
                    trackedInsertDocId = intId
                }
                id
            } catch (edb: Exception) {
                edb.printStackTrace()
                -1L
            }

            updateQueueStatus(queueId, "Syncing directly...", QueueItemPhase.PROCESSING)

            val activeBackendMode = settingsRepository.storageBackendMode.first()
            if (activeBackendMode == StorageBackendMode.LOCAL_PC) {
                val pcConfig = settingsRepository.localPcConfig.first()
                val pcCreds = LocalPcSecureStorage.loadCredentials(context)
                val pcFolderIdVal = settingsRepository.pcFolderId.first().ifBlank { LocalPcServerSpec.ROOT_FOLDER_ID }
                val pcFolderNameStr = settingsRepository.pcFolderName.first().ifBlank { pcConfig.rootLabel }
                if (!pcConfig.isConfiguredAndPaired || pcCreds == null) {
                    trackedInsertDocId?.let { inFlightDocIds.remove(it) }
                    postStatusMessage("Local PC Server not paired! Saved locally.", StatusBannerTone.WARNING)
                    updateQueueStatus(queueId, "Saved locally (Pair PC required)", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                    try { pending.compressedFile.delete() } catch (_: Exception) {}
                    pending.pageFiles?.forEach { file -> try { file.delete() } catch (_: Exception) {} }
                    return@launch
                }
                var shouldTriggerAutoRetry = false
                try {
                    var uploadParentId = pcFolderIdVal
                    val subFolderName = targetSubfolder.value.trim()
                    if (subFolderName.isNotEmpty()) {
                        postProcessing("Creating/finding PC folder: $subFolderName...")
                        updateQueueStatus(queueId, "Finding PC folder: $subFolderName...", QueueItemPhase.PROCESSING)
                        uploadParentId = getCachedOrFetchPcSubFolder(pcConfig, pcCreds, subFolderName, pcFolderIdVal)
                    }

                    var isJpgUploaded = false
                    var isPdfUploaded = false

                    if (format == UploadFormat.JPEG || format == UploadFormat.BOTH) {
                        postProcessing("Sending image to PC (${pcConfig.displayName})...")
                        updateQueueStatus(queueId, "Sending image to PC...", QueueItemPhase.PROCESSING)
                        isJpgUploaded = retryIO(times = 2) {
                            withPcAutoReconnect(pcConfig) { cfg ->
                                LocalPcDriveClient.uploadFile(
                                    config = cfg,
                                    creds = pcCreds,
                                    file = localCopy,
                                    mimeType = "image/jpeg",
                                    fileName = finalJpgName,
                                    parentId = uploadParentId
                                )
                            }
                        }
                    }

                    if (format == UploadFormat.PDF || format == UploadFormat.BOTH) {
                        if (!localPdf.exists()) {
                            throw java.io.FileNotFoundException("PDF file not found: ${localPdf.absolutePath}")
                        }
                        postProcessing("Sending PDF to PC (${pcConfig.displayName})...")
                        updateQueueStatus(queueId, "Sending PDF to PC...", QueueItemPhase.PROCESSING)
                        isPdfUploaded = retryIO(times = 2) {
                            withPcAutoReconnect(pcConfig) { cfg ->
                                LocalPcDriveClient.uploadFile(
                                    config = cfg,
                                    creds = pcCreds,
                                    file = localPdf,
                                    mimeType = "application/pdf",
                                    fileName = finalPdfName,
                                    parentId = uploadParentId
                                )
                            }
                        }
                    }

                    val overallSuccess = when (format) {
                        UploadFormat.BOTH -> isJpgUploaded && isPdfUploaded
                        UploadFormat.JPEG -> isJpgUploaded
                        UploadFormat.PDF -> isPdfUploaded
                    }
                    val builtPcPath = LocalPcServerSpec.buildDisplayPath(
                        mode = StorageBackendMode.LOCAL_PC,
                        pcServerName = pcConfig.displayName,
                        folderName = pcFolderNameStr,
                        subFolderName = subFolderName
                    )

                    if (overallSuccess && insertId != -1L) {
                        try {
                            database.documentDao().updateDocument(
                                DocumentEntity(
                                    id = insertId.toInt(),
                                    fileName = dbFileName,
                                    personName = checkedPersonName,
                                    documentType = checkedDocumentType,
                                    localFilePath = primaryLocalFile.absolutePath,
                                    timestamp = System.currentTimeMillis(),
                                    isUploaded = true,
                                    drivePath = builtPcPath
                                )
                            )
                        } catch (eup: Exception) {
                            eup.printStackTrace()
                        }
                    } else if (!overallSuccess) {
                        shouldTriggerAutoRetry = true
                    }

                    val msg = if (overallSuccess) {
                        "Success! Saved directly to PC (${pcConfig.displayName})"
                    } else {
                        "Saved locally — PC Wi-Fi upload will retry automatically."
                    }
                    postStatusMessage(
                        msg,
                        if (overallSuccess) StatusBannerTone.SUCCESS else StatusBannerTone.WARNING
                    )
                    updateQueueStatus(
                        queueId,
                        if (overallSuccess) "Saved to PC (${pcConfig.displayName})" else "Saved locally • Auto-retry scheduled",
                        if (overallSuccess) QueueItemPhase.COMPLETED else QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC
                    )
                    viewModelScope.launch {
                        kotlinx.coroutines.delay(3000)
                        if (statusMessage.value == msg) clearStatusMessage()
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    e.printStackTrace()
                    shouldTriggerAutoRetry = true
                    val errMsg = "Saved locally — PC Wi-Fi upload will retry automatically."
                    postStatusMessage(errMsg, StatusBannerTone.WARNING)
                    updateQueueStatus(queueId, "Saved locally • Auto-retry scheduled", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                } finally {
                    trackedInsertDocId?.let { inFlightDocIds.remove(it) }
                    try { pending.compressedFile.delete() } catch (_: Exception) {}
                    pending.pageFiles?.forEach { file -> try { file.delete() } catch (_: Exception) {} }
                    fetchDriveFiles(context)
                    if (shouldTriggerAutoRetry) {
                        autoRetryAttemptCount.set(0)
                        scheduleAutoRetryPendingUploads(reason = "pc_single_upload_failed", immediate = false)
                    }
                }
                return@launch
            }

            if (email.isNullOrEmpty()) {
                trackedInsertDocId?.let { inFlightDocIds.remove(it) }
                postStatusMessage("Error: Please sign in to sync with Drive! Saved locally.", StatusBannerTone.WARNING)
                updateQueueStatus(queueId, "Saved locally (Sign-In required)", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                try { pending.compressedFile.delete() } catch (el: Exception) {}
                pending.pageFiles?.forEach { file -> try { file.delete() } catch (e: Exception) {} }
                fetchDriveFiles(context)
                return@launch
            }

            var obtainedToken: String? = null
            var shouldTriggerAutoRetry = false
            try {
                obtainedToken = getAccessToken(context, email)
                if (obtainedToken == null) {
                    postStatusMessage("Saved locally — Drive upload will retry automatically.", StatusBannerTone.WARNING)
                    updateQueueStatus(queueId, "Saved locally • Auto-retry scheduled", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                    shouldTriggerAutoRetry = true
                    return@launch
                }

                var uploadParentId = folderId
                val subFolderName = targetSubfolder.value.trim()
                if (subFolderName.isNotEmpty()) {
                    postProcessing("Creating/finding target folder: $subFolderName...")
                    updateQueueStatus(queueId, "Finding target folder: $subFolderName...", QueueItemPhase.PROCESSING)
                    uploadParentId = getCachedOrFetchSubFolder(obtainedToken, subFolderName, folderId)
                }

                var isJpgUploaded = false
                var isPdfUploaded = false

                if (format == UploadFormat.JPEG || format == UploadFormat.BOTH) {
                    postProcessing("Uploading compressed image to Google Drive...")
                    updateQueueStatus(queueId, "Uploading image standard file...", QueueItemPhase.PROCESSING)
                    val (uploaded, freshToken) = uploadFileWithAuthRetry(
                        context = context,
                        email = email,
                        initialToken = obtainedToken,
                        onStatusUpdate = { updateQueueStatus(queueId, it, QueueItemPhase.PROCESSING) }
                    ) { token ->
                        GoogleDriveClient.uploadFile(
                            accessToken = token,
                            file = localCopy,
                            mimeType = "image/jpeg",
                            fileName = finalJpgName,
                            parentId = uploadParentId
                        )
                    }
                    isJpgUploaded = uploaded
                    if (freshToken != null) obtainedToken = freshToken
                }

                if (format == UploadFormat.PDF || format == UploadFormat.BOTH) {
                    if (!localPdf.exists()) {
                        throw java.io.FileNotFoundException("PDF file not found: ${localPdf.absolutePath}")
                    }
                    postProcessing("Uploading structured PDF to Google Drive...")
                    updateQueueStatus(queueId, "Uploading PDF to Drive...", QueueItemPhase.PROCESSING)
                    val (uploaded, freshToken) = uploadFileWithAuthRetry(
                        context = context,
                        email = email,
                        initialToken = obtainedToken,
                        onStatusUpdate = { updateQueueStatus(queueId, it, QueueItemPhase.PROCESSING) }
                    ) { token ->
                        GoogleDriveClient.uploadFile(
                            accessToken = token,
                            file = localPdf,
                            mimeType = "application/pdf",
                            fileName = finalPdfName,
                            parentId = uploadParentId
                        )
                    }
                    isPdfUploaded = uploaded
                    if (freshToken != null) obtainedToken = freshToken
                }

                val overallSuccess = if (format == UploadFormat.BOTH) isJpgUploaded && isPdfUploaded 
                                     else if (format == UploadFormat.JPEG) isJpgUploaded
                                     else isPdfUploaded

                val driveFolderNameStr = settingsRepository.driveFolderName.first() ?: "Root"
                val builtDrivePath = "My Drive/$driveFolderNameStr${if (subFolderName.isNotEmpty()) "/$subFolderName" else ""}"

                if (overallSuccess && insertId != -1L) {
                    try {
                        val updatedEntity = DocumentEntity(
                            id = insertId.toInt(),
                            fileName = dbFileName,
                            personName = checkedPersonName,
                            documentType = checkedDocumentType,
                            localFilePath = primaryLocalFile.absolutePath,
                            timestamp = System.currentTimeMillis(),
                            isUploaded = true,
                            drivePath = builtDrivePath
                        )
                        database.documentDao().updateDocument(updatedEntity)
                    } catch (eup: Exception) {
                        eup.printStackTrace()
                    }
                } else if (!overallSuccess) {
                    shouldTriggerAutoRetry = true
                }

                val msg = if (overallSuccess) {
                    "Success! Saved into your Google Drive"
                } else if (isJpgUploaded) {
                    "Uploaded Image, PDF upload failed — auto-retrying..."
                } else if (isPdfUploaded) {
                    "Uploaded PDF, Image upload failed — auto-retrying..."
                } else {
                    "Saved locally — Drive upload will retry automatically."
                }
                postStatusMessage(
                    msg,
                    if (overallSuccess) StatusBannerTone.SUCCESS else StatusBannerTone.WARNING
                )
                updateQueueStatus(
                    queueId,
                    if (overallSuccess) "Completed" else "Saved locally • Auto-retry scheduled",
                    if (overallSuccess) QueueItemPhase.COMPLETED else QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC
                )
                
                viewModelScope.launch {
                    kotlinx.coroutines.delay(3000)
                    if (statusMessage.value == msg) {
                        clearStatusMessage()
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                e.printStackTrace()
                shouldTriggerAutoRetry = true
                val errMsg = "Saved locally — Drive upload will retry automatically."
                postStatusMessage(errMsg, StatusBannerTone.WARNING)
                updateQueueStatus(queueId, "Saved locally • Auto-retry scheduled", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                obtainedToken?.let { invalidateCachedToken(context, it) }
                
                viewModelScope.launch {
                    kotlinx.coroutines.delay(4000)
                    if (statusMessage.value == errMsg) {
                        clearStatusMessage()
                    }
                }
            } finally {
                trackedInsertDocId?.let { inFlightDocIds.remove(it) }
                clearProcessingIfActive()
                try { pending.compressedFile.delete() } catch (el: Exception) {}
                pending.pageFiles?.forEach { file ->
                    try { file.delete() } catch (e: Exception) {}
                }
                updatePublicFolderSize()
                fetchDriveFiles(context)
                if (shouldTriggerAutoRetry) {
                    autoRetryAttemptCount.set(0)
                    scheduleAutoRetryPendingUploads(reason = "direct_upload_failed", immediate = false)
                }
            }
        }
    }

    private suspend fun executeBackgroundUpload(
        context: Context,
        queueId: String,
        compressedFile: File,
        checkedPersonName: String,
        checkedDocumentType: String,
        format: UploadFormat,
        existingDocId: Int? = null,
        pageFiles: List<File>? = null,
        customTargetSizeKb: Int? = null,
        previousFileName: String? = null,
        isAutoRetrySweep: Boolean = false,
        skipImageRecompress: Boolean = false
    ): Boolean {
        var obtainedToken: String? = null
        var finalJpgName = ""
        var finalPdfName = ""
        var oldJpgName: String? = null
        var oldPdfName: String? = null
        val activeTargetSize = (customTargetSizeKb ?: targetSizeKb.value)
            .coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
        var trackedNewDocId: Int? = null

        try {
            val isRetry = existingDocId != null
            var existingDoc: DocumentEntity? = null
            if (isRetry) {
                existingDoc = database.documentDao().getAllDocuments().first().find { it.id == existingDocId }
                val refOldName = previousFileName ?: existingDoc?.fileName
                if (refOldName != null) {
                    val refBase = refOldName.substringBeforeLast(".")
                    val refExt = refOldName.substringAfterLast(".", "").lowercase()
                    oldPdfName = "$refBase.pdf"
                    oldJpgName = if (refExt == "webp") "$refBase.webp" else "$refBase.jpeg"
                }
            }

            val finalNameBase: String
            if (isRetry && existingDoc != null) {
                finalNameBase = existingDoc.fileName.substringBeforeLast(".")
            } else {
                val useNameFirst = settingsRepository.nameBeforeType.first()
                val suffixId = java.util.UUID.randomUUID().toString().take(4)
                finalNameBase = LocalDocumentOcrParser.buildLocalFileNameBase(
                    personName = checkedPersonName,
                    documentType = checkedDocumentType,
                    nameBeforeType = useNameFirst,
                    uniqueSuffix = suffixId
                )
            }
            finalJpgName = "${finalNameBase}.jpeg"
            finalPdfName = "${finalNameBase}.pdf"

            val safeLocalJpg = File(context.filesDir, finalJpgName)
            val safeLocalPdf = File(context.filesDir, finalPdfName)

            val isPassportDocument = checkedDocumentType.startsWith("Passport", ignoreCase = true)
            val isDirectPdfOnlyRetry = format == UploadFormat.PDF &&
                compressedFile.exists() &&
                compressedFile.name.endsWith(".pdf", ignoreCase = true) &&
                (pageFiles == null || pageFiles.isEmpty())

            // 1. Prepare safeLocalJpg if required (skip redundant thumbnail recompression on PDF-only retries)
            if (!isDirectPdfOnlyRetry && (!safeLocalJpg.exists() || safeLocalJpg.length() == 0L)) {
                try {
                    if (isPassportDocument && compressedFile.exists()) {
                        if (compressedFile.absolutePath != safeLocalJpg.absolutePath) {
                            compressedFile.copyTo(safeLocalJpg, overwrite = true)
                        }
                    } else {
                        val isFromRawSinglePage = pageFiles != null && pageFiles.size == 1 && pageFiles.first().exists()
                        val sourceImage = if (isFromRawSinglePage) {
                            pageFiles!!.first()
                        } else if (compressedFile.exists() && compressedFile.name.endsWith(".pdf", ignoreCase = true)) {
                            ImageProcessor.getOrCreateThumbnailFile(context, compressedFile.absolutePath) ?: compressedFile
                        } else {
                            compressedFile
                        }
                        val canReuse = skipImageRecompress &&
                            !isFromRawSinglePage &&
                            compressedFile.exists() &&
                            compressedFile.length() > 0L &&
                            !compressedFile.name.endsWith(".pdf", ignoreCase = true)
                        if (canReuse) {
                            compressedFile.copyTo(safeLocalJpg, overwrite = true)
                        } else if (sourceImage.exists() && !sourceImage.name.endsWith(".pdf", ignoreCase = true)) {
                            val recompressed = ImageProcessor.compressImage(
                                file = sourceImage,
                                targetSizeKb = activeTargetSize,
                                format = compressionCodec.value,
                                autoEnhance = if (isFromRawSinglePage) autoEnhanceEnabled.value else false
                            )
                            recompressed.copyTo(safeLocalJpg, overwrite = true)
                            try { recompressed.delete() } catch (e: Exception) {}
                        } else if (compressedFile.exists() && !compressedFile.name.endsWith(".pdf", ignoreCase = true)) {
                            compressedFile.copyTo(safeLocalJpg, overwrite = true)
                        }
                    }

                    if (format == UploadFormat.JPEG || format == UploadFormat.BOTH) {
                        if (safeLocalJpg.exists()) {
                            ImageProcessor.exportToPublicDocuments(context, safeLocalJpg, finalJpgName, "image/jpeg")
                        }
                    }
                } catch (ecop: Exception) {
                    ecop.printStackTrace()
                }
            }

            // 2. Prepare safeLocalPdf if PDF format
            if (format == UploadFormat.PDF || format == UploadFormat.BOTH) {
                if (!safeLocalPdf.exists() || safeLocalPdf.length() == 0L) {
                    try {
                        if (compressedFile.exists() && compressedFile.name.endsWith(".pdf", ignoreCase = true) && (pageFiles == null || pageFiles.isEmpty())) {
                            // Already a valid PDF file on disk! Copy directly, never decode with BitmapFactory
                            if (compressedFile.absolutePath != safeLocalPdf.absolutePath) {
                                compressedFile.copyTo(safeLocalPdf, overwrite = true)
                            }
                        } else if (pageFiles != null && pageFiles.isNotEmpty()) {
                            ImageProcessor.convertToMultiPagePdf(pageFiles, safeLocalPdf, activeTargetSize, autoEnhance = autoEnhanceEnabled.value)
                        } else if (safeLocalJpg.exists() && safeLocalJpg.length() > 0L) {
                            ImageProcessor.convertToPdf(safeLocalJpg, safeLocalPdf, activeTargetSize, autoEnhance = autoEnhanceEnabled.value)
                        } else if (compressedFile.exists() && !compressedFile.name.endsWith(".pdf", ignoreCase = true)) {
                            ImageProcessor.convertToPdf(compressedFile, safeLocalPdf, activeTargetSize, autoEnhance = autoEnhanceEnabled.value)
                        }

                        if (safeLocalPdf.exists()) {
                            ImageProcessor.exportToPublicDocuments(context, safeLocalPdf, finalPdfName, "application/pdf")
                        }
                    } catch (ep: Exception) {
                        ep.printStackTrace()
                    }
                }
            }

            val dbFileName = if (format == UploadFormat.PDF || format == UploadFormat.BOTH) finalPdfName else finalJpgName
            val primaryLocalFile = if ((format == UploadFormat.PDF || format == UploadFormat.BOTH) && safeLocalPdf.exists()) safeLocalPdf else safeLocalJpg

            // Clean up obsolete previous local files only after confirming the replacement exists
            if (isRetry && existingDoc != null && primaryLocalFile.exists() && primaryLocalFile.length() > 0L) {
                val previousFile = File(existingDoc.localFilePath)
                if (previousFile.exists() &&
                    previousFile.absolutePath != safeLocalJpg.absolutePath &&
                    previousFile.absolutePath != safeLocalPdf.absolutePath) {
                    try { previousFile.delete() } catch (_: Exception) {}
                }
            }

            // Insert or Update local DB immediately with the actual matching file path
            // so even offline or unauthenticated edits reflect the generated PDF/JPEG path immediately
            val insertId = try {
                if (existingDocId != null) {
                    if (existingDoc != null && primaryLocalFile.exists()) {
                        database.documentDao().updateDocument(
                            existingDoc.copy(
                                fileName = dbFileName,
                                personName = checkedPersonName,
                                documentType = checkedDocumentType,
                                localFilePath = primaryLocalFile.absolutePath,
                                isUploaded = false,
                                timestamp = System.currentTimeMillis()
                            )
                        )
                    }
                    existingDocId.toLong()
                } else {
                    val newId = database.documentDao().insertDocument(
                        DocumentEntity(
                            fileName = dbFileName,
                            personName = checkedPersonName,
                            documentType = checkedDocumentType,
                            localFilePath = primaryLocalFile.absolutePath,
                            timestamp = System.currentTimeMillis(),
                            isUploaded = false,
                            drivePath = null
                        )
                    )
                    incrementUserScannedCount()
                    newId
                }
            } catch (edb: Exception) {
                edb.printStackTrace()
                existingDocId?.toLong() ?: -1L
            }

            if (insertId != -1L) {
                updateQueueDocId(queueId, insertId.toInt())
                if (existingDocId == null) {
                    val newDocIdInt = insertId.toInt()
                    inFlightDocIds.add(newDocIdInt)
                    trackedNewDocId = newDocIdInt
                }
            }

            val activeMode = settingsRepository.storageBackendMode.first()
            val subFolderName = targetSubfolder.value.trim()

            if (activeMode == StorageBackendMode.LOCAL_PC) {
                val pcConfig = settingsRepository.localPcConfig.first()
                val pcCreds = LocalPcSecureStorage.loadCredentials(context)
                if (!pcConfig.isConfiguredAndPaired || pcCreds == null) {
                    updateQueueStatus(queueId, "Saved locally (Pair PC required)", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                    return false
                }
                var pcUploadSuccess = false
                backgroundUploadMutex.withLock {
                    val pcDefaultFolderId = settingsRepository.pcFolderId.first().ifBlank { LocalPcServerSpec.ROOT_FOLDER_ID }
                    val pcDefaultFolderName = settingsRepository.pcFolderName.first().ifBlank { pcConfig.rootLabel }
                    val pendingPassportPrefs = context.getSharedPreferences("passport_pending_targets", Context.MODE_PRIVATE)
                    val pendingUploadPrefs = context.getSharedPreferences("pending_upload_targets", Context.MODE_PRIVATE)
                    val savedPendingRaw = if (isPassportDocument) {
                        pendingPassportPrefs.getString(dbFileName, null)
                    } else {
                        pendingUploadPrefs.getString(dbFileName, null)
                    }
                    val parsedPendingParts = savedPendingRaw?.split("|", limit = 2)

                    var uploadParentId: String
                    var resolvedCustomFolderName: String? = null
                    if (isPassportDocument) {
                        val rawFirst = parsedPendingParts?.getOrNull(0)?.trim().orEmpty()
                        val customName = parsedPendingParts?.getOrNull(1)?.takeIf { it.isNotBlank() }
                            ?: settingsRepository.pcPassportFolderName.first()?.takeIf { it.isNotBlank() }
                        if (rawFirst.startsWith("PC_SUBFOLDER:")) {
                            val subSpec = rawFirst.removePrefix("PC_SUBFOLDER:")
                            val baseParentId = LocalPcServerSpec.sanitizeRelativePath(
                                subSpec.substringBefore(":", pcDefaultFolderId)
                            ) ?: pcDefaultFolderId
                            val pendingSubName = subSpec.substringAfter(":", "").trim()
                            uploadParentId = if (pendingSubName.isNotEmpty()) {
                                updateQueueStatus(queueId, "Locating PC folder: $pendingSubName...", QueueItemPhase.PROCESSING)
                                getCachedOrFetchPcSubFolder(pcConfig, pcCreds, pendingSubName, baseParentId)
                            } else {
                                baseParentId
                            }
                            resolvedCustomFolderName = customName ?: pcDefaultFolderName
                        } else {
                            val rawCustom = rawFirst.removePrefix("PC:").takeIf { it.isNotBlank() && !it.startsWith("SUBFOLDER:") }
                            val safeCustom = rawCustom?.let { LocalPcServerSpec.sanitizeRelativePath(it) }
                            val customId = safeCustom
                                ?: settingsRepository.pcPassportFolderId.first()?.takeIf { it.isNotBlank() }
                            uploadParentId = customId ?: pcDefaultFolderId
                            resolvedCustomFolderName = customName ?: pcDefaultFolderName
                        }
                    } else if (!parsedPendingParts.isNullOrEmpty() && parsedPendingParts[0].startsWith("PC_SUBFOLDER:")) {
                        val subSpec = parsedPendingParts[0].removePrefix("PC_SUBFOLDER:")
                        val baseParentId = LocalPcServerSpec.sanitizeRelativePath(
                            subSpec.substringBefore(":", pcDefaultFolderId)
                        ) ?: pcDefaultFolderId
                        val pendingSubName = subSpec.substringAfter(":", "").trim()
                        uploadParentId = if (pendingSubName.isNotEmpty()) {
                            updateQueueStatus(queueId, "Locating PC folder: $pendingSubName...", QueueItemPhase.PROCESSING)
                            getCachedOrFetchPcSubFolder(pcConfig, pcCreds, pendingSubName, baseParentId)
                        } else {
                            baseParentId
                        }
                        resolvedCustomFolderName = parsedPendingParts.getOrNull(1)?.takeIf { it.isNotBlank() }
                    } else if (!parsedPendingParts.isNullOrEmpty() && parsedPendingParts[0].startsWith("PC:")) {
                        uploadParentId = LocalPcServerSpec.sanitizeRelativePath(
                            parsedPendingParts[0].removePrefix("PC:")
                        ) ?: pcDefaultFolderId
                        resolvedCustomFolderName = parsedPendingParts.getOrNull(1)?.takeIf { it.isNotBlank() }
                    } else {
                        uploadParentId = pcDefaultFolderId
                        if (subFolderName.isNotEmpty()) {
                            updateQueueStatus(queueId, "Locating PC folder: $subFolderName...", QueueItemPhase.PROCESSING)
                            uploadParentId = getCachedOrFetchPcSubFolder(pcConfig, pcCreds, subFolderName, pcDefaultFolderId)
                        }
                    }

                    var isJpgUploaded = false
                    var isPdfUploaded = false

                    if (format == UploadFormat.JPEG || format == UploadFormat.BOTH) {
                        if (!safeLocalJpg.exists()) {
                            throw java.io.FileNotFoundException("JPEG file not found: ${safeLocalJpg.absolutePath}")
                        }
                        updateQueueStatus(queueId, "Sending image to PC...", QueueItemPhase.PROCESSING)
                        isJpgUploaded = retryIO(times = 2) {
                            withPcAutoReconnect(pcConfig) { cfg ->
                                LocalPcDriveClient.uploadFile(
                                    config = cfg,
                                    creds = pcCreds,
                                    file = safeLocalJpg,
                                    mimeType = "image/jpeg",
                                    fileName = finalJpgName,
                                    parentId = uploadParentId,
                                    oldFileName = oldJpgName
                                )
                            }
                        }
                    }

                    if (format == UploadFormat.PDF || format == UploadFormat.BOTH) {
                        if (!safeLocalPdf.exists()) {
                            throw java.io.FileNotFoundException("PDF file not found: ${safeLocalPdf.absolutePath}")
                        }
                        updateQueueStatus(queueId, "Sending PDF to PC...", QueueItemPhase.PROCESSING)
                        isPdfUploaded = retryIO(times = 2) {
                            withPcAutoReconnect(pcConfig) { cfg ->
                                LocalPcDriveClient.uploadFile(
                                    config = cfg,
                                    creds = pcCreds,
                                    file = safeLocalPdf,
                                    mimeType = "application/pdf",
                                    fileName = finalPdfName,
                                    parentId = uploadParentId,
                                    oldFileName = oldPdfName
                                )
                            }
                        }
                    }

                    val overallSuccess = when (format) {
                        UploadFormat.BOTH -> isJpgUploaded && isPdfUploaded
                        UploadFormat.JPEG -> isJpgUploaded
                        UploadFormat.PDF -> isPdfUploaded
                    }

                    val builtPcPath = if (resolvedCustomFolderName != null) {
                        LocalPcServerSpec.buildDisplayPath(
                            mode = StorageBackendMode.LOCAL_PC,
                            pcServerName = pcConfig.displayName,
                            folderName = resolvedCustomFolderName
                        )
                    } else {
                        LocalPcServerSpec.buildDisplayPath(
                            mode = StorageBackendMode.LOCAL_PC,
                            pcServerName = pcConfig.displayName,
                            folderName = pcDefaultFolderName,
                            subFolderName = subFolderName
                        )
                    }

                    if (overallSuccess) {
                        if (isPassportDocument) {
                            pendingPassportPrefs.edit().remove(dbFileName).apply()
                        }
                        pendingUploadPrefs.edit().remove(dbFileName).apply()
                        if (insertId != -1L) {
                            try {
                                database.documentDao().updateDocument(
                                    DocumentEntity(
                                        id = insertId.toInt(),
                                        fileName = dbFileName,
                                        personName = checkedPersonName,
                                        documentType = checkedDocumentType,
                                        localFilePath = primaryLocalFile.absolutePath,
                                        timestamp = System.currentTimeMillis(),
                                        isUploaded = true,
                                        drivePath = builtPcPath
                                    )
                                )
                            } catch (eup: Exception) {
                                eup.printStackTrace()
                            }
                        }
                        fetchDriveFiles(context)
                        updateQueueStatus(queueId, "Saved to PC (${pcConfig.displayName})", QueueItemPhase.COMPLETED)
                        pcUploadSuccess = true
                    } else {
                        updateQueueStatus(queueId, "Saved locally • Auto-retry scheduled", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                    }
                }
                if (!pcUploadSuccess && !isAutoRetrySweep) {
                    showUploadFailedNotification(context, checkedPersonName, checkedDocumentType)
                    autoRetryAttemptCount.set(0)
                    scheduleAutoRetryPendingUploads(reason = "pc_background_upload_failed", immediate = false)
                }
                return pcUploadSuccess
            }

            updateQueueStatus(queueId, "Authorizing Google Drive...", QueueItemPhase.PROCESSING)
            
            val email = settingsRepository.googleEmail.first()
            val folderId = settingsRepository.driveFolderId.first()
            
            if (email.isNullOrEmpty()) {
                updateQueueStatus(queueId, "Saved locally (Sign-In required)", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                fetchDriveFiles(context)
                return false
            }

            var uploadSuccess = false

            backgroundUploadMutex.withLock {
                obtainedToken = getAccessToken(context, email)
                if (obtainedToken == null) {
                    updateQueueStatus(queueId, "Saved locally • Auto-retry scheduled", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                    fetchDriveFiles(context)
                    return@withLock
                }

                val pendingPassportPrefs = context.getSharedPreferences("passport_pending_targets", Context.MODE_PRIVATE)
                val pendingUploadPrefs = context.getSharedPreferences("pending_upload_targets", Context.MODE_PRIVATE)
                val savedPendingRaw = if (isPassportDocument) {
                    pendingPassportPrefs.getString(dbFileName, null)
                } else {
                    pendingUploadPrefs.getString(dbFileName, null)
                }
                val parsedPendingParts = savedPendingRaw?.split("|", limit = 2)

                var uploadParentId: String
                var resolvedCustomFolderName: String? = null
                if (isPassportDocument) {
                    val rawFirst = parsedPendingParts?.getOrNull(0)?.trim().orEmpty()
                    val customName = parsedPendingParts?.getOrNull(1)?.takeIf { it.isNotBlank() }
                        ?: settingsRepository.passportDriveFolderName.first()?.takeIf { it.isNotBlank() }
                    if (rawFirst.startsWith("SUBFOLDER:")) {
                        val subSpec = rawFirst.removePrefix("SUBFOLDER:")
                        val baseParentId = subSpec.substringBefore(":", folderId).ifBlank { folderId }
                        val pendingSubName = subSpec.substringAfter(":", "").trim()
                        uploadParentId = if (pendingSubName.isNotEmpty()) {
                            updateQueueStatus(queueId, "Locating folder: $pendingSubName...", QueueItemPhase.PROCESSING)
                            getCachedOrFetchSubFolder(obtainedToken!!, pendingSubName, baseParentId)
                        } else {
                            baseParentId
                        }
                        resolvedCustomFolderName = customName ?: (settingsRepository.driveFolderName.first() ?: "Root")
                    } else {
                        val customId = rawFirst.takeIf { it.isNotBlank() && !it.startsWith("PC") }
                            ?: settingsRepository.passportDriveFolderId.first()?.takeIf { it.isNotBlank() }
                        uploadParentId = customId ?: folderId
                        resolvedCustomFolderName = customName ?: (settingsRepository.driveFolderName.first() ?: "Root")
                    }
                } else if (!parsedPendingParts.isNullOrEmpty() && parsedPendingParts[0].startsWith("SUBFOLDER:")) {
                    val subSpec = parsedPendingParts[0].removePrefix("SUBFOLDER:")
                    val baseParentId = subSpec.substringBefore(":", folderId).ifBlank { folderId }
                    val pendingSubName = subSpec.substringAfter(":", "").trim()
                    uploadParentId = if (pendingSubName.isNotEmpty()) {
                        updateQueueStatus(queueId, "Locating folder: $pendingSubName...", QueueItemPhase.PROCESSING)
                        getCachedOrFetchSubFolder(obtainedToken!!, pendingSubName, baseParentId)
                    } else {
                        baseParentId
                    }
                    resolvedCustomFolderName = parsedPendingParts.getOrNull(1)?.takeIf { it.isNotBlank() }
                } else if (!parsedPendingParts.isNullOrEmpty() && parsedPendingParts[0].isNotBlank() && !parsedPendingParts[0].startsWith("PC")) {
                    uploadParentId = parsedPendingParts[0]
                    resolvedCustomFolderName = parsedPendingParts.getOrNull(1)?.takeIf { it.isNotBlank() }
                } else {
                    uploadParentId = folderId
                    if (subFolderName.isNotEmpty()) {
                        updateQueueStatus(queueId, "Locating folder: $subFolderName...", QueueItemPhase.PROCESSING)
                        uploadParentId = getCachedOrFetchSubFolder(obtainedToken!!, subFolderName, folderId)
                    }
                }

                var isJpgUploaded = false
                var isPdfUploaded = false

                if (format == UploadFormat.JPEG || format == UploadFormat.BOTH) {
                    if (!safeLocalJpg.exists()) {
                        throw java.io.FileNotFoundException("JPEG file not found: ${safeLocalJpg.absolutePath}")
                    }
                    updateQueueStatus(queueId, "Uploading image standard file...", QueueItemPhase.PROCESSING)
                    val (uploaded, freshToken) = uploadFileWithAuthRetry(
                        context = context,
                        email = email,
                        initialToken = obtainedToken,
                        onStatusUpdate = { updateQueueStatus(queueId, it, QueueItemPhase.PROCESSING) }
                    ) { token ->
                        GoogleDriveClient.uploadFile(
                            accessToken = token,
                            file = safeLocalJpg,
                            mimeType = "image/jpeg",
                            fileName = finalJpgName,
                            parentId = uploadParentId,
                            oldFileName = oldJpgName
                        )
                    }
                    isJpgUploaded = uploaded
                    if (freshToken != null) obtainedToken = freshToken
                }

                if (format == UploadFormat.PDF || format == UploadFormat.BOTH) {
                    if (!safeLocalPdf.exists()) {
                        throw java.io.FileNotFoundException("PDF file not found: ${safeLocalPdf.absolutePath}")
                    }
                    updateQueueStatus(queueId, "Uploading PDF to Drive...", QueueItemPhase.PROCESSING)
                    val (uploaded, freshToken) = uploadFileWithAuthRetry(
                        context = context,
                        email = email,
                        initialToken = obtainedToken,
                        onStatusUpdate = { updateQueueStatus(queueId, it, QueueItemPhase.PROCESSING) }
                    ) { token ->
                        GoogleDriveClient.uploadFile(
                            accessToken = token,
                            file = safeLocalPdf,
                            mimeType = "application/pdf",
                            fileName = finalPdfName,
                            parentId = uploadParentId,
                            oldFileName = oldPdfName
                        )
                    }
                    isPdfUploaded = uploaded
                    if (freshToken != null) obtainedToken = freshToken
                }

                val overallSuccess = when (format) {
                    UploadFormat.BOTH -> isJpgUploaded && isPdfUploaded
                    UploadFormat.JPEG -> isJpgUploaded
                    UploadFormat.PDF -> isPdfUploaded
                }

                val driveFolderNameStr = settingsRepository.driveFolderName.first() ?: "Root"
                val builtDrivePath = if (resolvedCustomFolderName != null) {
                    "My Drive/$resolvedCustomFolderName"
                } else {
                    "My Drive/$driveFolderNameStr${if (subFolderName.isNotEmpty()) "/$subFolderName" else ""}"
                }

                if (overallSuccess) {
                    if (isPassportDocument) {
                        pendingPassportPrefs.edit().remove(dbFileName).apply()
                    }
                    pendingUploadPrefs.edit().remove(dbFileName).apply()
                    if (insertId != -1L) {
                        try {
                            val updatedEntity = DocumentEntity(
                                id = insertId.toInt(),
                                fileName = dbFileName,
                                personName = checkedPersonName,
                                documentType = checkedDocumentType,
                                localFilePath = primaryLocalFile.absolutePath,
                                timestamp = System.currentTimeMillis(),
                                isUploaded = true,
                                drivePath = builtDrivePath
                            )
                            database.documentDao().updateDocument(updatedEntity)
                        } catch (eup: Exception) {
                            eup.printStackTrace()
                        }
                    }
                    fetchDriveFiles(context)
                    updateQueueStatus(queueId, "Completed", QueueItemPhase.COMPLETED)
                    uploadSuccess = true
                } else {
                    updateQueueStatus(queueId, "Saved locally • Auto-retry scheduled", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                }
            }

            if (!uploadSuccess) {
                if (!isAutoRetrySweep) {
                    showUploadFailedNotification(context, checkedPersonName, checkedDocumentType)
                    autoRetryAttemptCount.set(0)
                    scheduleAutoRetryPendingUploads(reason = "background_upload_failed", immediate = false)
                }
            }
            return uploadSuccess

        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: Exception) {
            e.printStackTrace()
            updateQueueStatus(queueId, "Saved locally • Auto-retry scheduled", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
            if (!isAutoRetrySweep) {
                showUploadFailedNotification(context, checkedPersonName, checkedDocumentType)
                autoRetryAttemptCount.set(0)
                scheduleAutoRetryPendingUploads(reason = "background_upload_exception", immediate = false)
            }
            return false
        } finally {
            trackedNewDocId?.let { inFlightDocIds.remove(it) }
            if (existingDocId == null) {
                try { compressedFile.delete() } catch (ex: Exception) {}
            }
            // Always clean up temporary pageFiles in cacheDir (both for new scans and edited documents)
            pageFiles?.forEach { file ->
                try { file.delete() } catch (ex: Exception) {}
            }
            updatePublicFolderSize()
        }
    }

    private suspend fun uploadFileWithAuthRetry(
        context: Context,
        email: String,
        initialToken: String?,
        onStatusUpdate: (String) -> Unit,
        uploadAction: suspend (token: String) -> Boolean
    ): Pair<Boolean, String?> {
        var currentToken = initialToken ?: getAccessToken(context, email)
        if (currentToken == null) {
            return Pair(false, null)
        }

        var attempts = 0
        val maxAttempts = 3
        var backoffDelay = 1500L

        while (attempts < maxAttempts) {
            val tokenToUse = currentToken ?: break
            attempts++
            try {
                val success = uploadAction(tokenToUse)
                if (success) {
                    return Pair(true, tokenToUse)
                }
            } catch (e: Exception) {
                val errMsg = e.message ?: ""
                android.util.Log.w("HomeViewModel", "Upload attempt $attempts failed: $errMsg", e)

                val isAuthError = errMsg.contains("401") ||
                        errMsg.contains("unauthorized", ignoreCase = true) ||
                        errMsg.contains("invalid_token", ignoreCase = true) ||
                        errMsg.contains("token", ignoreCase = true) ||
                        errMsg.contains("auth", ignoreCase = true)

                if (isAuthError) {
                    onStatusUpdate("Auth expired. Refreshing token...")
                    withContext(Dispatchers.IO) {
                        try {
                            com.google.android.gms.auth.GoogleAuthUtil.clearToken(context, tokenToUse)
                        } catch (ex: Exception) {
                            ex.printStackTrace()
                        }
                    }
                    val freshToken = getAccessToken(context, email)
                    if (freshToken == null) {
                        android.util.Log.e("HomeViewModel", "Failed to refresh token after auth error")
                        return Pair(false, null)
                    }
                    currentToken = freshToken
                    continue
                }

                if (attempts >= maxAttempts) {
                    throw e
                }

                onStatusUpdate("Network issue. Resuming ($attempts/$maxAttempts)...")
                kotlinx.coroutines.delay(backoffDelay)
                backoffDelay = (backoffDelay * 2).coerceAtMost(6000L)
            }
        }
        return Pair(false, currentToken)
    }

    suspend fun clearGoogleToken(context: Context, token: String) = withContext(Dispatchers.IO) {
        try {
            com.google.android.gms.auth.GoogleAuthUtil.clearToken(context, token)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private suspend fun <T> retryIO(
        times: Int = 3,
        initialDelay: Long = 1000,
        maxDelay: Long = 6000,
        factor: Double = 2.0,
        block: suspend () -> T
    ): T {
        var currentDelay = initialDelay
        repeat(times - 1) {
            try {
                return block()
            } catch (e: Exception) {
                e.printStackTrace()
                kotlinx.coroutines.delay(currentDelay)
                currentDelay = (currentDelay * factor).toLong().coerceAtMost(maxDelay)
            }
        }
        return block()
    }

    fun retryUpload(context: Context, docIds: Set<Int>) {
        viewModelScope.launch(Dispatchers.IO) {
            val docs = database.documentDao().getAllDocuments().first()
            val toUpload = docs.filter { it.id in docIds && !it.isUploaded }
            
            for (doc in toUpload) {
                if (!inFlightDocIds.add(doc.id)) {
                    continue
                }
                launch {
                    try {
                        val file = resolveLocalFileForRetry(doc)
                        if (file == null) {
                            android.util.Log.e("HomeViewModel", "Retry failed: file not found on disk for doc ${doc.id}: ${doc.localFilePath}")
                            postStatusMessage("Local file missing for ${doc.personName}. Cannot retry.", StatusBannerTone.ERROR)
                            return@launch
                        }

                        val isPdf = doc.fileName.endsWith(".pdf", ignoreCase = true)
                        val uploadFormat = if (isPdf) UploadFormat.PDF else UploadFormat.JPEG
                        val existingQueueItem = _activeQueue.value.find { it.docId == doc.id }
                        val queueId = existingQueueItem?.id ?: java.util.UUID.randomUUID().toString()

                        if (existingQueueItem != null) {
                            _activeQueue.update { list ->
                                list.map { item ->
                                    if (item.id == queueId) {
                                        item.copy(
                                            personName = doc.personName,
                                            documentType = doc.documentType,
                                            status = "Retrying upload...",
                                            phase = QueueItemPhase.PROCESSING,
                                            format = uploadFormat
                                        )
                                    } else item
                                }
                            }
                        } else {
                            _activeQueue.update { it + QueueItem(
                                id = queueId,
                                personName = doc.personName,
                                documentType = doc.documentType,
                                status = "Retrying upload...",
                                phase = QueueItemPhase.PROCESSING,
                                format = uploadFormat,
                                docId = doc.id
                            ) }
                        }

                        executeBackgroundUpload(
                            context = context,
                            queueId = queueId,
                            compressedFile = file,
                            checkedPersonName = doc.personName,
                            checkedDocumentType = doc.documentType,
                            format = uploadFormat,
                            existingDocId = doc.id
                        )
                    } finally {
                        inFlightDocIds.remove(doc.id)
                    }
                }
            }
        }
    }

    fun mergeDocumentsToPdf(context: Context, docIds: Set<Int>, fileName: String, folderId: String?, folderName: String, targetSizeKb: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val queueId = java.util.UUID.randomUUID().toString()
            try {
                val docs = database.documentDao().getAllDocuments().first()
                val selectedDocs = docs.filter { it.id in docIds }.sortedBy { it.timestamp }
                
                if (selectedDocs.isEmpty()) return@launch
                
                val cleanDisplayTitle = fileName.trim().removeSuffix(".pdf").removeSuffix(".PDF").trim().ifEmpty { "Merged_Document" }
                postProcessing("Merging ${selectedDocs.size} documents into PDF...")
                
                _activeQueue.update { it + QueueItem(
                    id = queueId,
                    personName = cleanDisplayTitle,
                    documentType = "Merged PDF (${selectedDocs.size} docs)",
                    status = "Starting...",
                    phase = QueueItemPhase.PROCESSING,
                    format = UploadFormat.PDF
                )}
                
                val tempDir = File(context.cacheDir, "merge_extract_${System.currentTimeMillis()}").apply { mkdirs() }
                val filesToMerge = mutableListOf<File>()

                for (doc in selectedDocs) {
                    val file = File(doc.localFilePath)
                    if (!file.exists()) continue
                    if (file.name.endsWith(".pdf", ignoreCase = true) || doc.fileName.endsWith(".pdf", ignoreCase = true)) {
                        val extracted = ImageProcessor.extractPagesFromPdf(context, file, tempDir)
                        filesToMerge.addAll(extracted)
                    } else {
                        filesToMerge.add(file)
                    }
                }
                
                if (filesToMerge.isEmpty()) {
                    postStatusMessage("No valid documents selected to merge.", StatusBannerTone.ERROR)
                    updateQueueStatus(queueId, "Failed: No documents", QueueItemPhase.FAILED)
                    try { tempDir.deleteRecursively() } catch (e: Exception) {}
                    return@launch
                }
                
                val finalFileName = if (fileName.endsWith(".pdf", ignoreCase = true)) fileName else "$fileName.pdf"
                val pdfFile = File(context.cacheDir, "merged_${java.util.UUID.randomUUID()}.pdf")
                
                updateQueueStatus(queueId, "Generating PDF...", QueueItemPhase.PROCESSING)
                try {
                    settingsRepository.recordRecentTargetSize(targetSizeKb)
                    val result = ImageProcessor.convertToMultiPagePdf(filesToMerge, pdfFile, targetSizeKb, autoEnhance = autoEnhanceEnabled.value)
                    try { tempDir.deleteRecursively() } catch (e: Exception) {}
                    if (result == null || !pdfFile.exists() || pdfFile.length() == 0L) {
                        postStatusMessage("Failed to create merged PDF (Try increasing target size).", StatusBannerTone.ERROR)
                        updateQueueStatus(queueId, "Failed: Generation error", QueueItemPhase.FAILED)
                        return@launch
                    }
                    
                    val safeLocalCopy = File(context.filesDir, "merged_${java.util.UUID.randomUUID()}.pdf")
                    pdfFile.inputStream().use { input ->
                        safeLocalCopy.outputStream().use { output -> input.copyTo(output) }
                    }
                    
                    ImageProcessor.exportToPublicDocuments(context, safeLocalCopy, finalFileName, "application/pdf")
                    
                    var isUploaded = false
                    val activeMode = settingsRepository.storageBackendMode.first()
                    val email = googleEmail.value
                    val pcConfig = settingsRepository.localPcConfig.first()
                    val pcCreds = if (activeMode == StorageBackendMode.LOCAL_PC) {
                        LocalPcSecureStorage.loadCredentials(context)
                    } else null
                    val hasRemoteConfigured = if (activeMode == StorageBackendMode.LOCAL_PC) {
                        pcConfig.isConfiguredAndPaired && pcCreds != null
                    } else {
                        !email.isNullOrEmpty()
                    }
                    val defaultDestName = if (activeMode == StorageBackendMode.LOCAL_PC) {
                        settingsRepository.pcFolderName.first().ifBlank { pcConfig.rootLabel }
                    } else {
                        settingsRepository.driveFolderName.first() ?: "Root"
                    }
                    val effectiveFolderName = folderName.trim().ifEmpty { defaultDestName }
                    val effectiveMergeFolderId = folderId ?: driveFolderId.value

                    if (activeMode == StorageBackendMode.LOCAL_PC && pcConfig.isConfiguredAndPaired && pcCreds != null) {
                        updateQueueStatus(queueId, "Sending merged PDF to PC...", QueueItemPhase.PROCESSING)
                        isUploaded = try {
                            retryIO(times = 2) {
                                withPcAutoReconnect(pcConfig) { cfg ->
                                    LocalPcDriveClient.uploadFile(
                                        config = cfg,
                                        creds = pcCreds,
                                        file = safeLocalCopy,
                                        mimeType = "application/pdf",
                                        fileName = finalFileName,
                                        parentId = effectiveMergeFolderId
                                    )
                                }
                            }
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (uploadEx: Exception) {
                            uploadEx.printStackTrace()
                            false
                        }
                    } else if (activeMode == StorageBackendMode.GOOGLE_DRIVE && !email.isNullOrEmpty()) {
                        updateQueueStatus(queueId, "Uploading PDF to Drive...", QueueItemPhase.PROCESSING)
                        val uploadParentId = folderId ?: settingsRepository.driveFolderId.first()

                        isUploaded = try {
                            val (uploaded, _) = uploadFileWithAuthRetry(
                                context = context,
                                email = email,
                                initialToken = null,
                                onStatusUpdate = { updateQueueStatus(queueId, it, QueueItemPhase.PROCESSING) }
                            ) { token ->
                                GoogleDriveClient.uploadFile(
                                    accessToken = token,
                                    file = safeLocalCopy,
                                    mimeType = "application/pdf",
                                    fileName = finalFileName,
                                    parentId = uploadParentId
                                )
                            }
                            uploaded
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (uploadEx: Exception) {
                            uploadEx.printStackTrace()
                            false
                        }
                    }

                    val builtDrivePath = if (isUploaded) {
                        LocalPcServerSpec.buildDisplayPath(
                            mode = activeMode,
                            pcServerName = pcConfig.displayName,
                            folderName = effectiveFolderName
                        )
                    } else null

                    if (!isUploaded && hasRemoteConfigured && effectiveMergeFolderId.isNotBlank()) {
                        val targetKey = if (activeMode == StorageBackendMode.LOCAL_PC) {
                            "PC:$effectiveMergeFolderId|$effectiveFolderName"
                        } else {
                            "$effectiveMergeFolderId|$effectiveFolderName"
                        }
                        context.getSharedPreferences("pending_upload_targets", Context.MODE_PRIVATE)
                            .edit()
                            .putString(finalFileName, targetKey)
                            .apply()
                    }

                    val mergedEntity = DocumentEntity(
                        fileName = finalFileName,
                        personName = cleanDisplayTitle,
                        documentType = "Merged PDF",
                        localFilePath = safeLocalCopy.absolutePath,
                        isUploaded = isUploaded,
                        drivePath = builtDrivePath,
                        timestamp = System.currentTimeMillis()
                    )
                    val id = database.documentDao().insertDocument(mergedEntity)
                    if (id != -1L) {
                        incrementUserScannedCount()
                        updateQueueDocId(queueId, id.toInt())
                    }
                    
                    val mergeSuccessPhase = if (isUploaded || !hasRemoteConfigured) QueueItemPhase.COMPLETED else QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC
                    val mergeStatusLabel = if (isUploaded || !hasRemoteConfigured) "Completed - Merged successfully!" else "Saved locally • Auto-retry scheduled"
                    updateQueueStatus(queueId, mergeStatusLabel, mergeSuccessPhase)
                    postStatusMessage(
                        if (isUploaded || !hasRemoteConfigured) "Merged successfully!" else "Merged locally — auto-retrying upload...",
                        if (isUploaded || !hasRemoteConfigured) StatusBannerTone.SUCCESS else StatusBannerTone.WARNING
                    )
                    updatePublicFolderSize()
                    if (isUploaded) {
                        fetchDriveFiles(context)
                    } else if (hasRemoteConfigured) {
                        autoRetryAttemptCount.set(0)
                        scheduleAutoRetryPendingUploads(reason = "merge_upload_failed", immediate = false)
                    }
                } finally {
                    // BUG FIX: always clean up temp pdfFile from cacheDir to avoid cache bloat
                    try { pdfFile.delete() } catch (ed: Exception) {}
                }
                
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                e.printStackTrace()
                postStatusMessage("Merge failed: ${e.message}", StatusBannerTone.ERROR)
                updateQueueStatus(queueId, "Failed: ${e.message}", QueueItemPhase.FAILED)
            } finally {
                clearProcessingIfActive()
            }
        }
    }

    fun uploadInBackground(
        context: Context,
        personName: String,
        documentType: String,
        format: UploadFormat,
        customTargetSizeKb: Int? = null
    ) {
        cancelPendingLayoutJob()
        val pending = _pendingDocuments.value.firstOrNull() ?: return
        _pendingDocuments.update { it.drop(1) } // dismiss dialog immediately to allow continued scanning

        val checkedPersonName = if (personName.trim().isEmpty() || personName.trim().equals("Unknown", ignoreCase = true)) {
            "Client_${System.currentTimeMillis() % 100000}"
        } else {
            personName.trim()
        }
        val checkedDocumentType = if (documentType.trim().isEmpty()) {
            "Document"
        } else {
            documentType.trim()
        }

        val queueId = pending.queueId

        // Update existing queue item status
        _activeQueue.update { it.map { item ->
            if (item.id == queueId) item.copy(
                personName = checkedPersonName,
                documentType = checkedDocumentType,
                format = format,
                status = "Queued...",
                phase = QueueItemPhase.PROCESSING
            ) else item
        } }

        viewModelScope.launch {
            val usedKb = (customTargetSizeKb ?: targetSizeKb.value)
                .coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
            settingsRepository.recordRecentTargetSize(usedKb)
            val useSingleSheetPdf = MultiPageLayoutSpec.isSingleComposedSheetPdf(
                pending.layoutMode,
                pending.isAutoA4IdSheet
            )
            val isFromRawSinglePage = pending.pageFiles != null &&
                pending.pageFiles.size == 1 &&
                pending.pageFiles.first().exists()
            val canReusePreview = MultiPageLayoutSpec.shouldReuseCompressedPreview(
                previewExists = pending.compressedFile.exists(),
                previewLengthBytes = if (pending.compressedFile.exists()) pending.compressedFile.length() else 0L,
                previewTargetSizeKb = pending.previewTargetSizeKb,
                previewCodec = pending.previewCodec,
                requestedTargetSizeKb = usedKb,
                requestedCodec = compressionCodec.value,
                isFromRawSinglePage = isFromRawSinglePage
            )
            try {
                executeBackgroundUpload(
                    context,
                    queueId,
                    pending.compressedFile,
                    checkedPersonName,
                    checkedDocumentType,
                    format,
                    pageFiles = if (!useSingleSheetPdf) pending.pageFiles else null,
                    customTargetSizeKb = customTargetSizeKb,
                    skipImageRecompress = canReusePreview
                )
            } finally {
                if (useSingleSheetPdf) {
                    pending.pageFiles?.forEach { file ->
                        try { file.delete() } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    private fun updateQueueStatus(
        id: String,
        status: String,
        phase: QueueItemPhase = inferQueuePhaseFromStatus(status)
    ) {
        _activeQueue.update { currentList ->
            currentList.map { item ->
                if (item.id == id) item.copy(status = status, phase = phase) else item
            }
        }
    }

    private fun inferQueuePhaseFromStatus(status: String): QueueItemPhase = when {
        status.equals("Cancelled", ignoreCase = true) -> QueueItemPhase.CANCELLED
        status.equals("Awaiting Confirmation", ignoreCase = true) -> QueueItemPhase.AWAITING_CONFIRMATION
        status.startsWith("Completed", ignoreCase = true) -> QueueItemPhase.COMPLETED
        status.startsWith("Saved locally", ignoreCase = true) -> QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC
        status.startsWith("Failed", ignoreCase = true) -> QueueItemPhase.FAILED
        else -> QueueItemPhase.PROCESSING
    }

    private fun updateQueueDocId(id: String, docId: Int) {
        _activeQueue.update { currentList ->
            currentList.map { item ->
                if (item.id == id) item.copy(docId = docId) else item
            }
        }
    }

    private fun parseDocumentAnalysisResult(content: String): DocumentAnalysisResult? {
        try {
            val format = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
            var parsed: DocumentAnalysisResult? = null
            
            // Try direct parse first
            val jsonStartIndex = content.indexOf("{")
            val jsonEndIndex = content.lastIndexOf("}")
            if (jsonStartIndex != -1 && jsonEndIndex != -1 && jsonEndIndex > jsonStartIndex) {
                val cleanJson = content.substring(jsonStartIndex, jsonEndIndex + 1).trim()
                try {
                    parsed = format.decodeFromString<DocumentAnalysisResult>(cleanJson)
                } catch (inner: Exception) {
                    inner.printStackTrace()
                }
            }
            
            if (parsed == null) {
                // Highly resilient Regex Fallback: parses correct fields even from malformed/embedded JSON outputs
                val nameRegex = """"(?:personName|name)"\s*:\s*"([^"]+)"""".toRegex(RegexOption.IGNORE_CASE)
                val typeRegex = """"(?:documentType|type)"\s*:\s*"([^"]+)"""".toRegex(RegexOption.IGNORE_CASE)
                
                val nameMatch = nameRegex.find(content)?.groups?.get(1)?.value
                val typeMatch = typeRegex.find(content)?.groups?.get(1)?.value
                
                if (nameMatch != null || typeMatch != null) {
                    parsed = DocumentAnalysisResult(
                        personName = nameMatch?.trim() ?: "Unknown",
                        documentType = typeMatch?.trim() ?: "Document"
                    )
                }
            }

            if (parsed != null) {
                val sanName = sanitizePersonName(parsed.personName)
                val sanType = sanitizeDocumentType(parsed.documentType, content)
                return DocumentAnalysisResult(personName = sanName, documentType = sanType)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    private suspend fun analyzeDocumentWithNvidia(base64Image: String): DocumentAnalysisResult? {
        val apiKey = try {
            com.example.BuildConfig::class.java.getField("NVIDIA_API_KEY").get(null) as? String
        } catch (e: Exception) {
            null
        }?.takeIf { it.isNotBlank() } ?: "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"
        
        val prompt = """
            You are an elite, industrial-grade document scanner & OCR specialist.
            Your task is to analyze the document image with 100% precision.
            1. Extract the holder's / primary person's full name. Look under fields like "Name", "Full Name", "नाम", "Name of Holder", etc. Crucial: Do NOT select field labels, parents' names, or address lines.
            2. Extract the document type (e.g., Aadhaar Card, PAN Card, Passport, Voter ID, Driving License, Marksheet, Ration Card).
            
            Return ONLY a valid JSON object matching this schema (do NOT include any conversational text or markdown blocks):
            {
                "personName": "Meticulously Extracted Name",
                "documentType": "Meticulously Extracted Document Type"
            }
        """.trimIndent()

        val nvidiaModels = listOf(
            "nvidia/llama-3.2-90b-vision-instruct",
            "meta/llama-3.2-90b-vision-instruct",
            "nvidia/llama-3.2-11b-vision-instruct",
            "meta/llama-3.2-11b-vision-instruct"
        )

        for (modelName in nvidiaModels) {
            val request = com.example.network.NvidiaChatRequest(
                model = modelName,
                messages = listOf(
                    com.example.network.NvidiaMessage(
                        role = "user",
                        content = listOf(
                            com.example.network.NvidiaContent(type = "text", text = prompt),
                            com.example.network.NvidiaContent(
                                type = "image_url",
                                image_url = com.example.network.NvidiaImageUrl(url = "data:image/jpeg;base64,$base64Image")
                            )
                        )
                    )
                ),
                temperature = 0.1f
            )

            try {
                val authHeader = "Bearer $apiKey"
                val response = com.example.network.NvidiaRetrofitClient.service.getChatCompletion(authHeader, request)
                val content = response.choices?.firstOrNull()?.message?.content
                if (content != null) {
                    val parsed = parseDocumentAnalysisResult(content)
                    if (parsed != null) {
                        return parsed
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                // Log and try the next configured NVIDIA NIM model
            }
        }

        // Fall back to Gemini API if all Nvidia models failed
        return analyzeDocument(base64Image)
    }

    private suspend fun analyzeDocument(base64Image: String): DocumentAnalysisResult? {
        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isEmpty() || apiKey == "MY_GEMINI_API_KEY") return null

        val prompt = """
            You are an expert document OCR engine. Analyze this document image and classify it precisely.
            Detect common Indian IDs like Voter ID, Aadhaar Card, PAN Card, Passport, Driving License, or generic ones like Bill, Marksheet.
            Crucially distinguish between Voter ID (Election Commission, EPIC) and Aadhaar (UIDAI, Unique Identification).
            Extract the primary person's exact name on the document. Do not capture labels like "Name:", "Father's Name:", or structural text.
            Return a JSON object strictly matching this schema:
            {
                "personName": "Extracted Name",
                "documentType": "Extracted Document Type (e.g. Voter ID, Aadhaar Card)"
            }
        """.trimIndent()

        val jsonSchema = buildJsonObject {
            put("type", "OBJECT")
            put("properties", buildJsonObject {
                put("personName", buildJsonObject { put("type", "STRING") })
                put("documentType", buildJsonObject { put("type", "STRING") })
            })
            put("required", kotlinx.serialization.json.buildJsonArray { 
                add(kotlinx.serialization.json.JsonPrimitive("personName"))
                add(kotlinx.serialization.json.JsonPrimitive("documentType"))
            })
        }

        val request = GenerateContentRequest(
            contents = listOf(
                Content(
                    parts = listOf(
                        Part(text = prompt),
                        Part(inlineData = InlineData("image/jpeg", base64Image))
                    )
                )
            ),
            generationConfig = GenerationConfig(
                temperature = 0.1f // low temp for deterministic output
            )
        )

        val geminiModels = listOf(
            "gemini-2.0-flash",
            "gemini-1.5-flash",
            "gemini-1.5-pro",
            "gemini-2.0-flash-lite"  // BUG FIX: was "gemini-3.5-flash" which doesn't exist
        )

        for (model in geminiModels) {
            try {
                val response = GeminiRetrofitClient.service.generateContent(model, apiKey, request)
                val textResponse = response.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text
                if (textResponse != null) {
                    val parsed = parseDocumentAnalysisResult(textResponse)
                    if (parsed != null) {
                        return parsed
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                // Log and try next Gemini fallback model (e.g. flash -> pro -> experimentals)
            }
        }
        return null
    }

    private fun encodeFileToBase64(file: File): String {
        var bmp: Bitmap? = null
        return try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, options)

            var inSampleSize = 1
            val reqSize = 1024
            val maxDim = maxOf(options.outWidth, options.outHeight)
            if (maxDim > 0) {
                while (maxDim / (inSampleSize * 2) >= reqSize) {
                    inSampleSize *= 2
                }
            }

            options.inJustDecodeBounds = false
            options.inSampleSize = inSampleSize
            bmp = BitmapFactory.decodeFile(file.absolutePath, options)
            if (bmp == null) {
                return if (file.length() <= 4L * 1024L * 1024L) {
                    Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                } else {
                    ""
                }
            }

            if (bmp.width > reqSize || bmp.height > reqSize) {
                val scale = reqSize.toFloat() / maxOf(bmp.width, bmp.height)
                val sw = (bmp.width * scale).toInt().coerceAtLeast(1)
                val sh = (bmp.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(bmp, sw, sh, true)
                if (scaled != bmp) {
                    bmp.recycle()
                    bmp = scaled
                }
            }

            val stream = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 82, stream)
            Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
        } catch (t: Throwable) {
            t.printStackTrace()
            if (file.length() <= 4L * 1024L * 1024L) {
                runCatching { Base64.encodeToString(file.readBytes(), Base64.NO_WRAP) }.getOrDefault("")
            } else {
                ""
            }
        } finally {
            try {
                if (bmp != null && !bmp.isRecycled) bmp.recycle()
            } catch (_: Exception) {}
        }
    }

    private suspend fun analyzeDocumentLocally(imageFile: File): DocumentAnalysisResult =
        LocalOcrRunner.analyzeImageFile(imageFile)

    private fun extractLocalDetails(fullText: String): DocumentAnalysisResult =
        com.example.data.LocalDocumentOcrParser.extractDetails(fullText)

    private fun sanitizePersonName(detectedName: String): String =
        com.example.data.LocalDocumentOcrParser.sanitizePersonName(detectedName)

    private fun sanitizeDocumentType(detectedType: String, keywordText: String = ""): String =
        com.example.data.LocalDocumentOcrParser.sanitizeDocumentType(detectedType, keywordText)

    private fun isBlacklistedLine(line: String): Boolean =
        com.example.data.LocalDocumentOcrParser.isBlacklistedLine(line)

    private fun isValidLatinName(line: String): Boolean =
        com.example.data.LocalDocumentOcrParser.isValidLatinName(line)

    fun deleteSelectedDocuments(docIds: Set<Int>) {
        if (docIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val allDocs = database.documentDao().getAllDocuments().first()
                val toDelete = allDocs.filter { it.id in docIds }
                for (doc in toDelete) {
                    try {
                        val file = File(doc.localFilePath)
                        if (file.exists()) file.delete()
                        val basePath = doc.localFilePath.substringBeforeLast(".")
                        val siblingJpg = File("$basePath.jpeg")
                        if (siblingJpg.exists()) siblingJpg.delete()
                        val siblingWebp = File("$basePath.webp")
                        if (siblingWebp.exists()) siblingWebp.delete()
                        val siblingPdf = File("$basePath.pdf")
                        if (siblingPdf.exists()) siblingPdf.delete()
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
                database.documentDao().deleteDocumentsByIds(docIds.toList())
                updatePublicFolderSize()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun clearAllData(deletePublicFiles: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Wipe Room database and clear in-memory queues
                database.documentDao().deleteAllDocuments()
                _activeQueue.value = emptyList()
                _pendingDocuments.value = emptyList()

                // Delete cached files
                context.cacheDir.listFiles()?.forEach { file ->
                    file.deleteRecursively()
                }
                
                context.externalCacheDir?.listFiles()?.forEach { file ->
                    file.deleteRecursively()
                }

                // Delete internally saved document files while strictly preserving the DataStore preferences directory
                context.filesDir.listFiles()?.forEach { file ->
                    if (!file.name.equals("datastore", ignoreCase = true)) {
                        file.deleteRecursively()
                    }
                }

                if (deletePublicFiles) {
                    // Delete public documents
                    com.example.data.ImageProcessor.clearPublicDocuments(context)
                }
                updatePublicFolderSize()
                postStatusMessage("Local storage & cache cleaned successfully.", StatusBannerTone.SUCCESS)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun showUploadFailedNotification(context: Context, personName: String, docType: String) {
        val channelId = "upload_failures_channel"
        val channelName = "Upload Status"
        val notificationId = (System.currentTimeMillis() % 100000).toInt()

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                channelName,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications for failed document uploads to Google Drive"
            }
            notificationManager.createNotificationChannel(channel)
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notificationBuilder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Drive Upload Queued")
            .setContentText("Saved $personName's $docType locally — retrying automatically in background.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        try {
            notificationManager.notify(notificationId, notificationBuilder.build())
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun saveAndUploadPassportPhoto(
        context: Context,
        sourceTempFile: File,
        customClientName: String,
        isPrintSheet: Boolean,
        targetFolderId: String?,
        targetFolderName: String,
        uploadToDrive: Boolean,
        sheetPhotoCount: Int = 8,
        targetSubfolderName: String = "",
        onResult: (Boolean, String, Boolean) -> Unit
    ) {
        viewModelScope.launch {
            val cleanSubfolder = targetSubfolderName.trim()
            val resolvedNameSeed = customClientName.trim().ifEmpty { cleanSubfolder }
            val cleanClient = LocalDocumentOcrParser.sanitizeFileNameToken(resolvedNameSeed)
                .ifEmpty { "Client_${System.currentTimeMillis() % 10000}" }
            val safeSheetCount = sheetPhotoCount.coerceIn(1, 16)
            val docTypeLabel = if (isPrintSheet) "Passport_${safeSheetCount}Sheet" else "Passport_Photo"
            val suffix = java.util.UUID.randomUUID().toString().take(4)
            val useNameFirst = settingsRepository.nameBeforeType.first()
            val finalFileName = "${LocalDocumentOcrParser.buildLocalFileNameBase(cleanClient, docTypeLabel, useNameFirst, suffix)}.jpeg"

            val queueId = java.util.UUID.randomUUID().toString()
            val humanDocType = if (isPrintSheet) "Passport 4×6 Sheet ($safeSheetCount Photos)" else "Passport Single Photo"

            if (uploadToDrive) {
                _activeQueue.update {
                    it + QueueItem(
                        id = queueId,
                        personName = cleanClient.replace("_", " "),
                        documentType = humanDocType,
                        status = "Preparing passport JPEG...",
                        phase = QueueItemPhase.PROCESSING,
                        format = UploadFormat.JPEG
                    )
                }
            }

            try {
                val persistentFile = withContext(Dispatchers.IO) {
                    val dest = File(context.filesDir, finalFileName)
                    sourceTempFile.copyTo(dest, overwrite = true)
                    ImageProcessor.exportToPublicDocuments(context, dest, finalFileName, "image/jpeg")
                    try { sourceTempFile.delete() } catch (_: Exception) {}
                    dest
                }

                var isUploadedToDrive = false
                val activeMode = settingsRepository.storageBackendMode.first()
                val email = googleEmail.value
                val pcConfig = settingsRepository.localPcConfig.first()
                val pcCreds = if (activeMode == StorageBackendMode.LOCAL_PC) {
                    LocalPcSecureStorage.loadCredentials(context)
                } else null
                val isTargetReady = if (activeMode == StorageBackendMode.LOCAL_PC) {
                    pcConfig.isConfiguredAndPaired && pcCreds != null
                } else {
                    !email.isNullOrBlank()
                }
                val baseFolderId = targetFolderId?.ifBlank { "root" } ?: "root"
                val baseFolderName = targetFolderName.trim().ifEmpty {
                    if (activeMode == StorageBackendMode.LOCAL_PC) pcConfig.rootLabel else "My Drive"
                }
                val displayFolderLabel = if (cleanSubfolder.isNotEmpty()) {
                    "$baseFolderName/$cleanSubfolder"
                } else {
                    baseFolderName
                }

                if (uploadToDrive && activeMode == StorageBackendMode.LOCAL_PC && pcConfig.isConfiguredAndPaired && pcCreds != null) {
                    postProcessing("Sending $humanDocType to PC ($displayFolderLabel)...")
                    updateQueueStatus(queueId, "Sending to PC ($displayFolderLabel)...", QueueItemPhase.PROCESSING)
                    isUploadedToDrive = try {
                        val effectiveParentId = if (cleanSubfolder.isNotEmpty()) {
                            updateQueueStatus(queueId, "Locating PC folder: $cleanSubfolder...", QueueItemPhase.PROCESSING)
                            getCachedOrFetchPcSubFolder(pcConfig, pcCreds, cleanSubfolder, baseFolderId)
                        } else {
                            baseFolderId
                        }
                        retryIO(times = 2) {
                            withPcAutoReconnect(pcConfig) { cfg ->
                                LocalPcDriveClient.uploadFile(
                                    config = cfg,
                                    creds = pcCreds,
                                    file = persistentFile,
                                    mimeType = "image/jpeg",
                                    fileName = finalFileName,
                                    parentId = effectiveParentId
                                )
                            }
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (uploadEx: Exception) {
                        uploadEx.printStackTrace()
                        false
                    }
                } else if (uploadToDrive && activeMode == StorageBackendMode.GOOGLE_DRIVE && !email.isNullOrBlank()) {
                    postProcessing("Uploading $humanDocType to Drive ($displayFolderLabel)...")
                    updateQueueStatus(queueId, "Uploading to $displayFolderLabel...", QueueItemPhase.PROCESSING)

                    isUploadedToDrive = try {
                        val (uploaded, _) = uploadFileWithAuthRetry(
                            context = context,
                            email = email,
                            initialToken = null,
                            onStatusUpdate = { statusText ->
                                updateQueueStatus(queueId, statusText, QueueItemPhase.PROCESSING)
                            }
                        ) { token ->
                            val effectiveParentId = if (cleanSubfolder.isNotEmpty()) {
                                updateQueueStatus(queueId, "Locating folder: $cleanSubfolder...", QueueItemPhase.PROCESSING)
                                getCachedOrFetchSubFolder(token, cleanSubfolder, baseFolderId)
                            } else {
                                baseFolderId
                            }
                            GoogleDriveClient.uploadFile(
                                accessToken = token,
                                file = persistentFile,
                                mimeType = "image/jpeg",
                                fileName = finalFileName,
                                parentId = effectiveParentId
                            )
                        }
                        uploaded
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (uploadEx: Exception) {
                        uploadEx.printStackTrace()
                        false
                    }
                }

                val builtDrivePath = if (isUploadedToDrive) {
                    LocalPcServerSpec.buildDisplayPath(
                        mode = activeMode,
                        pcServerName = pcConfig.displayName,
                        folderName = baseFolderName,
                        subFolderName = cleanSubfolder
                    )
                } else null
                if (uploadToDrive && !isUploadedToDrive) {
                    val encodedTarget = when {
                        activeMode == StorageBackendMode.LOCAL_PC && cleanSubfolder.isNotEmpty() ->
                            "PC_SUBFOLDER:$baseFolderId:$cleanSubfolder|$displayFolderLabel"
                        activeMode == StorageBackendMode.LOCAL_PC ->
                            "PC:$baseFolderId|$baseFolderName"
                        cleanSubfolder.isNotEmpty() ->
                            "SUBFOLDER:$baseFolderId:$cleanSubfolder|$displayFolderLabel"
                        else ->
                            "$baseFolderId|$baseFolderName"
                    }
                    context.getSharedPreferences("passport_pending_targets", Context.MODE_PRIVATE)
                        .edit()
                        .putString(finalFileName, encodedTarget)
                        .apply()
                }
                val entity = DocumentEntity(
                    fileName = finalFileName,
                    personName = cleanClient.replace("_", " "),
                    documentType = humanDocType,
                    localFilePath = persistentFile.absolutePath,
                    timestamp = System.currentTimeMillis(),
                    isUploaded = isUploadedToDrive,
                    drivePath = builtDrivePath
                )
                val insertedId = withContext(Dispatchers.IO) {
                    database.documentDao().insertDocument(entity)
                }
                if (insertedId != -1L) {
                    incrementUserScannedCount()
                    if (uploadToDrive) {
                        updateQueueDocId(queueId, insertedId.toInt())
                    }
                }

                updatePublicFolderSize()

                val finalKb = ((persistentFile.length() + 512L) / 1024L).coerceAtLeast(1L)
                val destBrand = if (activeMode == StorageBackendMode.LOCAL_PC) "PC (${pcConfig.displayName})" else "Google Drive"

                if (uploadToDrive) {
                    if (isUploadedToDrive) {
                        updateQueueStatus(queueId, "Saved to $displayFolderLabel (${finalKb} KB)", QueueItemPhase.COMPLETED)
                        postStatusMessage("Uploaded $finalFileName (${finalKb} KB) to $destBrand ($displayFolderLabel)", StatusBannerTone.SUCCESS)
                        fetchDriveFiles(context)
                        onResult(true, "Uploaded to $destBrand ($displayFolderLabel) • ${finalKb} KB ($finalFileName)", true)
                    } else if (!isTargetReady) {
                        val needMsg = if (activeMode == StorageBackendMode.LOCAL_PC) "Pair PC Server" else "Sign in to Drive"
                        updateQueueStatus(queueId, "Saved locally ($needMsg)", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                        postStatusMessage("Saved locally (${finalKb} KB). $needMsg to upload.", StatusBannerTone.WARNING)
                        onResult(false, "Saved to phone ($finalFileName, ${finalKb} KB), but $destBrand is not connected.", false)
                    } else {
                        updateQueueStatus(queueId, "Saved locally • Auto-retry scheduled", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                        postStatusMessage("Saved locally (${finalKb} KB) — upload will retry automatically.", StatusBannerTone.WARNING)
                        autoRetryAttemptCount.set(0)
                        scheduleAutoRetryPendingUploads(reason = "passport_upload_failed", immediate = false)
                        onResult(false, "Saved to phone ($finalFileName, ${finalKb} KB). Upload failed — retrying automatically in background.", false)
                    }
                } else {
                    postStatusMessage("Saved $finalFileName (${finalKb} KB) to Documents/Dasmo Scan", StatusBannerTone.SUCCESS)
                    onResult(true, "Saved ${finalKb} KB to Documents/Dasmo Scan/$finalFileName", false)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                e.printStackTrace()
                if (uploadToDrive) {
                    updateQueueStatus(queueId, "Failed: ${e.message}", QueueItemPhase.FAILED)
                }
                postStatusMessage("Passport save failed: ${e.message}", StatusBannerTone.ERROR)
                onResult(false, "Failed: ${e.localizedMessage ?: e.message ?: "Unknown error"}", false)
            }
        }
    }

    fun saveAndUploadPrintPdf(
        context: Context,
        sourcePdfFile: File,
        customJobTitle: String,
        pageCount: Int,
        targetFolderId: String?,
        targetFolderName: String,
        uploadToDrive: Boolean,
        onResult: (success: Boolean, message: String, uploadedToCloud: Boolean, savedFile: File?) -> Unit
    ) {
        viewModelScope.launch {
            val cleanTitle = LocalDocumentOcrParser.sanitizeFileNameToken(customJobTitle)
                .ifEmpty { "PrintJob_${System.currentTimeMillis() % 10000}" }
            val safePages = pageCount.coerceAtLeast(1)
            val suffix = java.util.UUID.randomUUID().toString().take(4)
            val useNameFirst = settingsRepository.nameBeforeType.first()
            val finalFileName = "${LocalDocumentOcrParser.buildLocalFileNameBase(cleanTitle, "Print_A4", useNameFirst, suffix)}.pdf"

            val queueId = java.util.UUID.randomUUID().toString()
            val humanDocType = "Print Studio"

            if (uploadToDrive) {
                _activeQueue.update {
                    it + QueueItem(
                        id = queueId,
                        personName = cleanTitle.replace("_", " "),
                        documentType = "$humanDocType (${safePages}p)",
                        status = "Preparing print-ready PDF...",
                        phase = QueueItemPhase.PROCESSING,
                        format = UploadFormat.PDF
                    )
                }
            }

            try {
                val persistentFile = withContext(Dispatchers.IO) {
                    val dest = File(context.filesDir, finalFileName)
                    sourcePdfFile.copyTo(dest, overwrite = true)
                    ImageProcessor.exportToPublicDocuments(context, dest, finalFileName, "application/pdf")
                    try { sourcePdfFile.delete() } catch (_: Exception) {}
                    dest
                }

                var isUploadedToDrive = false
                val activeMode = settingsRepository.storageBackendMode.first()
                val email = googleEmail.value
                val pcConfig = settingsRepository.localPcConfig.first()
                val pcCreds = if (activeMode == StorageBackendMode.LOCAL_PC) {
                    LocalPcSecureStorage.loadCredentials(context)
                } else null
                val isTargetReady = if (activeMode == StorageBackendMode.LOCAL_PC) {
                    pcConfig.isConfiguredAndPaired && pcCreds != null
                } else {
                    !email.isNullOrBlank()
                }
                val effectiveFolderId = targetFolderId?.ifBlank { "root" } ?: "root"
                val effectiveFolderName = targetFolderName.trim().ifEmpty {
                    if (activeMode == StorageBackendMode.LOCAL_PC) pcConfig.rootLabel else "My Drive"
                }

                if (uploadToDrive && activeMode == StorageBackendMode.LOCAL_PC && pcConfig.isConfiguredAndPaired && pcCreds != null) {
                    postProcessing("Sending A4 Print PDF ($safePages page${if (safePages == 1) "" else "s"}) to PC ($effectiveFolderName)...")
                    updateQueueStatus(queueId, "Sending to PC ($effectiveFolderName)...", QueueItemPhase.PROCESSING)
                    isUploadedToDrive = try {
                        retryIO(times = 2) {
                            withPcAutoReconnect(pcConfig) { cfg ->
                                LocalPcDriveClient.uploadFile(
                                    config = cfg,
                                    creds = pcCreds,
                                    file = persistentFile,
                                    mimeType = "application/pdf",
                                    fileName = finalFileName,
                                    parentId = effectiveFolderId
                                )
                            }
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (uploadEx: Exception) {
                        uploadEx.printStackTrace()
                        false
                    }
                } else if (uploadToDrive && activeMode == StorageBackendMode.GOOGLE_DRIVE && !email.isNullOrBlank()) {
                    postProcessing("Uploading A4 Print PDF ($safePages page${if (safePages == 1) "" else "s"}) to $effectiveFolderName...")
                    updateQueueStatus(queueId, "Uploading to $effectiveFolderName...", QueueItemPhase.PROCESSING)

                    isUploadedToDrive = try {
                        val (uploaded, _) = uploadFileWithAuthRetry(
                            context = context,
                            email = email,
                            initialToken = null,
                            onStatusUpdate = { statusText ->
                                updateQueueStatus(queueId, statusText, QueueItemPhase.PROCESSING)
                            }
                        ) { token ->
                            GoogleDriveClient.uploadFile(
                                accessToken = token,
                                file = persistentFile,
                                mimeType = "application/pdf",
                                fileName = finalFileName,
                                parentId = effectiveFolderId
                            )
                        }
                        uploaded
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (uploadEx: Exception) {
                        uploadEx.printStackTrace()
                        false
                    }
                }

                val builtDrivePath = if (isUploadedToDrive) {
                    LocalPcServerSpec.buildDisplayPath(
                        mode = activeMode,
                        pcServerName = pcConfig.displayName,
                        folderName = effectiveFolderName
                    )
                } else null
                if (uploadToDrive && !isUploadedToDrive) {
                    val encodedTarget = if (activeMode == StorageBackendMode.LOCAL_PC) {
                        "PC:$effectiveFolderId|$effectiveFolderName"
                    } else {
                        "$effectiveFolderId|$effectiveFolderName"
                    }
                    context.getSharedPreferences("pending_upload_targets", Context.MODE_PRIVATE)
                        .edit()
                        .putString(finalFileName, encodedTarget)
                        .apply()
                }

                val entity = DocumentEntity(
                    fileName = finalFileName,
                    personName = cleanTitle.replace("_", " "),
                    documentType = humanDocType,
                    localFilePath = persistentFile.absolutePath,
                    timestamp = System.currentTimeMillis(),
                    isUploaded = isUploadedToDrive,
                    drivePath = builtDrivePath
                )
                val insertedId = withContext(Dispatchers.IO) {
                    database.documentDao().insertDocument(entity)
                }
                if (insertedId != -1L) {
                    incrementUserScannedCount()
                    if (uploadToDrive) {
                        updateQueueDocId(queueId, insertedId.toInt())
                    }
                }

                updatePublicFolderSize()

                val finalKb = ((persistentFile.length() + 512L) / 1024L).coerceAtLeast(1L)
                val sizeLabel = if (finalKb >= 1024L) {
                    String.format(java.util.Locale.US, "%.2f MB", finalKb / 1024.0)
                } else {
                    "$finalKb KB"
                }
                val destBrand = if (activeMode == StorageBackendMode.LOCAL_PC) "PC (${pcConfig.displayName})" else "Print Folder"

                if (uploadToDrive) {
                    if (isUploadedToDrive) {
                        updateQueueStatus(queueId, "Saved to $effectiveFolderName ($sizeLabel)", QueueItemPhase.COMPLETED)
                        postStatusMessage("Uploaded $finalFileName ($sizeLabel) to $destBrand ($effectiveFolderName)", StatusBannerTone.SUCCESS)
                        fetchDriveFiles(context)
                        onResult(true, "Sent $safePages-page A4 PDF ($sizeLabel) to $effectiveFolderName", true, persistentFile)
                    } else if (!isTargetReady) {
                        val needMsg = if (activeMode == StorageBackendMode.LOCAL_PC) "Pair PC Server" else "Sign in to Drive"
                        updateQueueStatus(queueId, "Saved locally ($needMsg)", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                        postStatusMessage("Print PDF saved locally ($sizeLabel). $needMsg to upload.", StatusBannerTone.WARNING)
                        onResult(true, "Saved to Documents/Dasmo Scan ($sizeLabel). $needMsg to sync.", false, persistentFile)
                    } else {
                        updateQueueStatus(queueId, "Saved locally • Auto-retry scheduled", QueueItemPhase.SAVED_LOCALLY_NEEDS_SYNC)
                        postStatusMessage("Print PDF saved locally ($sizeLabel) — uploading in background.", StatusBannerTone.WARNING)
                        autoRetryAttemptCount.set(0)
                        scheduleAutoRetryPendingUploads(reason = "print_pdf_upload_failed", immediate = false)
                        onResult(true, "Saved locally ($sizeLabel). Upload retrying automatically in background.", false, persistentFile)
                    }
                } else {
                    postStatusMessage("Print PDF saved ($sizeLabel) to Documents/Dasmo Scan", StatusBannerTone.SUCCESS)
                    onResult(true, "Saved $safePages-page A4 PDF ($sizeLabel) to Documents/Dasmo Scan", false, persistentFile)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                e.printStackTrace()
                if (uploadToDrive) {
                    updateQueueStatus(queueId, "Failed: ${e.message}", QueueItemPhase.FAILED)
                }
                postStatusMessage("Print PDF save failed: ${e.message}", StatusBannerTone.ERROR)
                onResult(false, "Failed: ${e.localizedMessage ?: e.message ?: "Unknown error"}", false, null)
            } finally {
                clearProcessingIfActive()
            }
        }
    }

    private fun cleanupShrinkPdfTempFile() {
        try {
            activeShrinkTempFile?.delete()
        } catch (_: Exception) {}
        activeShrinkTempFile = null
    }

    fun resetShrinkPdfState() {
        shrinkPdfJob?.cancel()
        shrinkPdfJob = null
        cleanupShrinkPdfTempFile()
        _shrinkPdfUiState.value = ShrinkPdfUiState.Idle
    }

    fun inspectExternalPdfForShrink(context: Context, uri: Uri) {
        shrinkPdfJob?.cancel()
        _shrinkPdfUiState.value = ShrinkPdfUiState.Inspecting
        shrinkPdfJob = viewModelScope.launch(Dispatchers.IO) {
            cleanupShrinkPdfTempFile()
            var copiedTempFile: File? = null
            try {
                val displayName = resolveDisplayNameFromUri(context, uri)
                val resolvedMime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
                val lowerName = displayName.lowercase()

                val rawTempFile = File(context.cacheDir, "shrink_src_${System.currentTimeMillis()}.tmp")
                copiedTempFile = rawTempFile
                val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                    rawTempFile.outputStream().use { output -> input.copyTo(output) }
                    true
                } ?: false

                if (!copied || !rawTempFile.exists() || rawTempFile.length() <= 0L) {
                    try { rawTempFile.delete() } catch (_: Exception) {}
                    _shrinkPdfUiState.value = ShrinkPdfUiState.Error("Could not read the selected file.")
                    return@launch
                }

                val header = ByteArray(16)
                val headerRead = rawTempFile.inputStream().use { it.read(header) }
                val hasPdfMagic = headerRead >= 5 &&
                    com.example.data.PortalCaptureSpec.isPdfMagicBytes(header.copyOf(headerRead))

                val imageBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (!hasPdfMagic) {
                    BitmapFactory.decodeFile(rawTempFile.absolutePath, imageBounds)
                }
                val decodesAsImage = !hasPdfMagic && imageBounds.outWidth > 0 && imageBounds.outHeight > 0

                val isImageFile = when {
                    hasPdfMagic -> false
                    decodesAsImage -> true
                    resolvedMime.startsWith("image/") -> true
                    lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") ||
                        lowerName.endsWith(".png") || lowerName.endsWith(".webp") -> true
                    else -> false
                }

                val finalExt = if (isImageFile) "img" else "pdf"
                val typedTempFile = File(context.cacheDir, "shrink_src_${System.currentTimeMillis()}.$finalExt")
                val tempFile = if (rawTempFile.renameTo(typedTempFile)) typedTempFile else rawTempFile
                copiedTempFile = tempFile

                if (isImageFile) {
                    when (val inspected = ImageProcessor.inspectImageFile(tempFile)) {
                        is ImageProcessor.ImageInspectResult.Ready -> {
                            activeShrinkTempFile = tempFile
                            var detectedPerson: String? = null
                            var detectedDocType: String? = null
                            var suggestedBaseName: String? = null
                            try {
                                val ocrResult = analyzeDocumentLocally(tempFile)
                                val sanPerson = sanitizePersonName(ocrResult.personName)
                                val sanType = sanitizeDocumentType(ocrResult.documentType)
                                if (!sanPerson.equals("Unknown", ignoreCase = true)) {
                                    detectedPerson = sanPerson
                                }
                                if (!sanType.equals("Document", ignoreCase = true)) {
                                    detectedDocType = sanType
                                }
                                if (LocalDocumentOcrParser.isGenericCameraOrMessagingFileName(displayName)) {
                                    val useNameFirst = settingsRepository.nameBeforeType.first()
                                    suggestedBaseName = when {
                                        detectedPerson != null -> LocalDocumentOcrParser.buildLocalFileNameBase(
                                            personName = detectedPerson,
                                            documentType = detectedDocType ?: "Document",
                                            nameBeforeType = useNameFirst
                                        )
                                        detectedDocType != null -> LocalDocumentOcrParser.sanitizeFileNameToken(detectedDocType)
                                        else -> null
                                    }
                                }
                            } catch (_: Exception) {}

                            _shrinkPdfUiState.value = ShrinkPdfUiState.Selected(
                                sourceUri = uri,
                                tempSourceFile = tempFile,
                                displayName = displayName,
                                originalBytes = inspected.fileSizeBytes,
                                pageCount = 1,
                                sourceKind = ImageProcessor.ShrinkSourceKind.IMAGE,
                                imageWidthPx = inspected.widthPx,
                                imageHeightPx = inspected.heightPx,
                                suggestedOutputBaseName = suggestedBaseName,
                                detectedPersonName = detectedPerson,
                                detectedDocumentType = detectedDocType
                            )
                        }
                        is ImageProcessor.ImageInspectResult.Error -> {
                            try { tempFile.delete() } catch (_: Exception) {}
                            _shrinkPdfUiState.value = ShrinkPdfUiState.Error(inspected.message)
                        }
                    }
                } else {
                    when (val inspected = ImageProcessor.inspectPdfFile(tempFile)) {
                        is ImageProcessor.PdfInspectResult.Ready -> {
                            activeShrinkTempFile = tempFile
                            var detectedPerson: String? = null
                            var detectedDocType: String? = null
                            var suggestedBaseName: String? = null
                            try {
                                val ocrResult = LocalOcrRunner.analyzePdfFirstPage(tempFile)
                                val sanPerson = sanitizePersonName(ocrResult.personName)
                                val sanType = sanitizeDocumentType(ocrResult.documentType)
                                if (!sanPerson.equals("Unknown", ignoreCase = true)) {
                                    detectedPerson = sanPerson
                                }
                                if (!sanType.equals("Document", ignoreCase = true)) {
                                    detectedDocType = sanType
                                }
                                if (LocalDocumentOcrParser.isGenericCameraOrMessagingFileName(displayName)) {
                                    val useNameFirst = settingsRepository.nameBeforeType.first()
                                    suggestedBaseName = when {
                                        detectedPerson != null -> LocalDocumentOcrParser.buildLocalFileNameBase(
                                            personName = detectedPerson,
                                            documentType = detectedDocType ?: "Document",
                                            nameBeforeType = useNameFirst
                                        )
                                        detectedDocType != null -> LocalDocumentOcrParser.sanitizeFileNameToken(detectedDocType)
                                        else -> null
                                    }
                                }
                            } catch (_: Exception) {}

                            _shrinkPdfUiState.value = ShrinkPdfUiState.Selected(
                                sourceUri = uri,
                                tempSourceFile = tempFile,
                                displayName = displayName,
                                originalBytes = inspected.fileSizeBytes,
                                pageCount = inspected.pageCount,
                                sourceKind = ImageProcessor.ShrinkSourceKind.PDF,
                                suggestedOutputBaseName = suggestedBaseName,
                                detectedPersonName = detectedPerson,
                                detectedDocumentType = detectedDocType
                            )
                        }
                        is ImageProcessor.PdfInspectResult.Error -> {
                            try { tempFile.delete() } catch (_: Exception) {}
                            _shrinkPdfUiState.value = ShrinkPdfUiState.Error(inspected.message)
                        }
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                try { copiedTempFile?.delete() } catch (_: Exception) {}
                throw ce
            } catch (t: Throwable) {
                t.printStackTrace()
                try { copiedTempFile?.delete() } catch (_: Exception) {}
                _shrinkPdfUiState.value = ShrinkPdfUiState.Error(
                    "Unable to open file: ${t.localizedMessage ?: t.message ?: "Unknown error"}"
                )
            }
        }
    }

    private fun resolveDisplayNameFromUri(context: Context, uri: Uri): String {
        try {
            context.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)?.trim()
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Exception) {}
        val segment = uri.lastPathSegment?.substringAfterLast('/')?.trim()
        return if (!segment.isNullOrBlank()) segment else "Document"
    }

    fun runShrinkExistingPdf(
        context: Context,
        targetSizeKb: Int,
        autoEnhance: Boolean,
        uploadToDrive: Boolean,
        customOutputBaseName: String,
        outputAsPdf: Boolean = true
    ) {
        val current = _shrinkPdfUiState.value as? ShrinkPdfUiState.Selected ?: return
        val isImageSource = current.sourceKind == ImageProcessor.ShrinkSourceKind.IMAGE
        val finalOutputPdf = !isImageSource || outputAsPdf
        val outExt = if (finalOutputPdf) "pdf" else "jpeg"
        val outMimeType = if (finalOutputPdf) "application/pdf" else "image/jpeg"
        val docTypeLabel = if (finalOutputPdf) "Compressed PDF" else "Compressed Image"

        // Transition synchronously before launching IO coroutine to prevent double-tap duplicate runs
        _shrinkPdfUiState.value = ShrinkPdfUiState.Compressing(
            displayName = current.displayName,
            originalBytes = current.originalBytes,
            pageCount = current.pageCount,
            progressFraction = 0.05f,
            statusLabel = if (isImageSource) {
                "Preparing image for compression..."
            } else {
                "Preparing ${current.pageCount} page${if (current.pageCount == 1) "" else "s"}..."
            },
            sourceKind = current.sourceKind
        )
        shrinkPdfJob = viewModelScope.launch(Dispatchers.IO) {
            val safeTargetKb = targetSizeKb.coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
            settingsRepository.recordRecentTargetSize(safeTargetKb)
            val sanitizedBase = customOutputBaseName
                .trim()
                .replace(Regex("\\.(pdf|jpe?g|png|webp)$", RegexOption.IGNORE_CASE), "")
                .replace(Regex("[^A-Za-z0-9._\\- ]"), "_")
                .trim()
                .ifEmpty { if (finalOutputPdf) "Compressed_Document" else "Compressed_Image" }
            val uniqueSuffix = java.util.UUID.randomUUID().toString().take(4)
            val finalFileName = "${sanitizedBase}_$uniqueSuffix.$outExt"
            val outputFile = File(context.filesDir, finalFileName)

            try {
                val outcome = if (isImageSource) {
                    ImageProcessor.compressExistingImage(
                        context = context,
                        sourceImageFile = current.tempSourceFile,
                        outputFile = outputFile,
                        targetSizeKb = safeTargetKb,
                        outputAsPdf = finalOutputPdf,
                        codec = "JPEG",
                        autoEnhance = autoEnhance
                    ) { progress, statusText ->
                        _shrinkPdfUiState.value = ShrinkPdfUiState.Compressing(
                            displayName = current.displayName,
                            originalBytes = current.originalBytes,
                            pageCount = 1,
                            progressFraction = progress,
                            statusLabel = statusText,
                            sourceKind = current.sourceKind
                        )
                    }
                } else {
                    ImageProcessor.compressExistingPdf(
                        context = context,
                        sourcePdfFile = current.tempSourceFile,
                        outputPdfFile = outputFile,
                        targetSizeKb = safeTargetKb,
                        autoEnhance = autoEnhance
                    ) { progress, statusText ->
                        _shrinkPdfUiState.value = ShrinkPdfUiState.Compressing(
                            displayName = current.displayName,
                            originalBytes = current.originalBytes,
                            pageCount = current.pageCount,
                            progressFraction = progress,
                            statusLabel = statusText,
                            sourceKind = current.sourceKind
                        )
                    }
                }

                when (outcome) {
                    is ImageProcessor.PdfShrinkOutcome.Failure -> {
                        try { outputFile.delete() } catch (_: Exception) {}
                        _shrinkPdfUiState.value = ShrinkPdfUiState.Error(outcome.message)
                    }
                    is ImageProcessor.PdfShrinkOutcome.Success -> {
                        ImageProcessor.exportToPublicDocuments(
                            context = context,
                            sourceFile = outcome.outputFile,
                            fileName = finalFileName,
                            mimeType = outMimeType
                        )

                        val activeMode = settingsRepository.storageBackendMode.first()
                        val email = settingsRepository.googleEmail.first()
                        val pcConfig = settingsRepository.localPcConfig.first()
                        val pcCreds = if (activeMode == StorageBackendMode.LOCAL_PC) {
                            LocalPcSecureStorage.loadCredentials(context)
                        } else null

                        val defaultFolderId = if (activeMode == StorageBackendMode.LOCAL_PC) {
                            settingsRepository.pcFolderId.first().ifBlank { LocalPcServerSpec.ROOT_FOLDER_ID }
                        } else {
                            settingsRepository.driveFolderId.first().ifBlank { "root" }
                        }
                        val defaultFolderName = if (activeMode == StorageBackendMode.LOCAL_PC) {
                            settingsRepository.pcFolderName.first().ifBlank { pcConfig.rootLabel }
                        } else {
                            settingsRepository.driveFolderName.first() ?: "My Drive"
                        }
                        val subFolderName = targetSubfolder.value.trim()
                        val driveFolderLabel = if (subFolderName.isNotEmpty()) {
                            "$defaultFolderName/$subFolderName"
                        } else {
                            defaultFolderName
                        }

                        var isUploadedToDrive = false
                        var resolvedParentId = defaultFolderId
                        var subfolderResolved = subFolderName.isEmpty()
                        val shouldAttemptDrive = uploadToDrive && if (activeMode == StorageBackendMode.LOCAL_PC) {
                            pcConfig.isConfiguredAndPaired && pcCreds != null
                        } else {
                            !email.isNullOrBlank()
                        }
                        val destShortName = if (activeMode == StorageBackendMode.LOCAL_PC) "PC (${pcConfig.displayName})" else "Google Drive"

                        if (shouldAttemptDrive) {
                            _shrinkPdfUiState.value = ShrinkPdfUiState.Compressing(
                                displayName = current.displayName,
                                originalBytes = current.originalBytes,
                                pageCount = outcome.pageCount,
                                progressFraction = 0.96f,
                                statusLabel = if (finalOutputPdf) {
                                    "Uploading shrunk PDF to $destShortName..."
                                } else {
                                    "Uploading shrunk image to $destShortName..."
                                },
                                sourceKind = current.sourceKind
                            )

                            isUploadedToDrive = try {
                                if (activeMode == StorageBackendMode.LOCAL_PC && pcCreds != null) {
                                    if (subFolderName.isNotEmpty()) {
                                        resolvedParentId = getCachedOrFetchPcSubFolder(
                                            pcConfig,
                                            pcCreds,
                                            subFolderName,
                                            defaultFolderId
                                        )
                                        subfolderResolved = true
                                    }
                                    retryIO(times = 2) {
                                        withPcAutoReconnect(pcConfig) { cfg ->
                                            LocalPcDriveClient.uploadFile(
                                                config = cfg,
                                                creds = pcCreds,
                                                file = outcome.outputFile,
                                                mimeType = outMimeType,
                                                fileName = finalFileName,
                                                parentId = resolvedParentId
                                            )
                                        }
                                    }
                                } else {
                                    val initialToken = getAccessToken(context, email!!)
                                    if (initialToken != null) {
                                        if (subFolderName.isNotEmpty()) {
                                            resolvedParentId = getCachedOrFetchSubFolder(
                                                initialToken,
                                                subFolderName,
                                                defaultFolderId
                                            )
                                            subfolderResolved = true
                                        }
                                        val (uploaded, _) = uploadFileWithAuthRetry(
                                            context = context,
                                            email = email,
                                            initialToken = initialToken,
                                            onStatusUpdate = { statusMsg ->
                                                _shrinkPdfUiState.value = ShrinkPdfUiState.Compressing(
                                                    displayName = current.displayName,
                                                    originalBytes = current.originalBytes,
                                                    pageCount = outcome.pageCount,
                                                    progressFraction = 0.97f,
                                                    statusLabel = statusMsg,
                                                    sourceKind = current.sourceKind
                                                )
                                            }
                                        ) { token ->
                                            GoogleDriveClient.uploadFile(
                                                accessToken = token,
                                                file = outcome.outputFile,
                                                mimeType = outMimeType,
                                                fileName = finalFileName,
                                                parentId = resolvedParentId
                                            )
                                        }
                                        uploaded
                                    } else {
                                        false
                                    }
                                }
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (uploadEx: Exception) {
                                uploadEx.printStackTrace()
                                false
                            }
                        }

                        if (shouldAttemptDrive && !isUploadedToDrive) {
                            val safeSub = subFolderName.replace("|", "_")
                            val safeLabel = driveFolderLabel.replace("|", "/")
                            val encodedTarget = if (activeMode == StorageBackendMode.LOCAL_PC) {
                                if (subfolderResolved) {
                                    "PC:$resolvedParentId|$safeLabel"
                                } else {
                                    "PC_SUBFOLDER:$defaultFolderId:$safeSub|$safeLabel"
                                }
                            } else {
                                if (subfolderResolved) {
                                    "$resolvedParentId|$safeLabel"
                                } else {
                                    "SUBFOLDER:$defaultFolderId:$safeSub|$safeLabel"
                                }
                            }
                            context.getSharedPreferences("pending_upload_targets", Context.MODE_PRIVATE)
                                .edit()
                                .putString(finalFileName, encodedTarget)
                                .apply()
                        }

                        val keptSuggestedName = !current.suggestedOutputBaseName.isNullOrBlank() &&
                            sanitizedBase.equals(current.suggestedOutputBaseName, ignoreCase = true)
                        val entity = DocumentEntity(
                            fileName = finalFileName,
                            personName = if (keptSuggestedName && !current.detectedPersonName.isNullOrBlank()) {
                                current.detectedPersonName
                            } else {
                                sanitizedBase.replace("_", " ")
                            },
                            documentType = if (keptSuggestedName && !current.detectedDocumentType.isNullOrBlank()) {
                                current.detectedDocumentType
                            } else {
                                current.detectedDocumentType ?: docTypeLabel
                            },
                            localFilePath = outcome.outputFile.absolutePath,
                            timestamp = System.currentTimeMillis(),
                            isUploaded = isUploadedToDrive,
                            drivePath = if (isUploadedToDrive) {
                                LocalPcServerSpec.buildDisplayPath(
                                    mode = activeMode,
                                    pcServerName = pcConfig.displayName,
                                    folderName = driveFolderLabel
                                )
                            } else null
                        )
                        val insertedId = database.documentDao().insertDocument(entity)
                        if (insertedId != -1L) {
                            incrementUserScannedCount()
                        }

                        updatePublicFolderSize()
                        cleanupShrinkPdfTempFile()

                        if (isUploadedToDrive) {
                            fetchDriveFiles(context)
                        } else if (shouldAttemptDrive) {
                            autoRetryAttemptCount.set(0)
                            scheduleAutoRetryPendingUploads(reason = "shrink_file_upload_failed", immediate = false)
                        }

                        val finalKb = ((outcome.compressedBytes + 512L) / 1024L).coerceAtLeast(1L)
                        val shortType = if (finalOutputPdf) "PDF" else "Image"
                        postStatusMessage(
                            if (isUploadedToDrive) {
                                "Shrunk $shortType to ${finalKb} KB & uploaded to $destShortName!"
                            } else if (shouldAttemptDrive) {
                                "Shrunk $shortType to ${finalKb} KB — auto-uploading to $destShortName in background."
                            } else {
                                "Shrunk $shortType saved (${finalKb} KB) to Documents/Dasmo Scan"
                            },
                            if (!shouldAttemptDrive || isUploadedToDrive) StatusBannerTone.SUCCESS else StatusBannerTone.WARNING
                        )

                        _shrinkPdfUiState.value = ShrinkPdfUiState.Completed(
                            outputFileName = finalFileName,
                            originalBytes = outcome.originalBytes,
                            compressedBytes = outcome.compressedBytes,
                            pageCount = outcome.pageCount,
                            savedFile = outcome.outputFile,
                            uploadRequested = shouldAttemptDrive,
                            isUploadedToDrive = isUploadedToDrive,
                            driveFolderLabel = driveFolderLabel,
                            outputMimeType = outMimeType
                        )
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                try { outputFile.delete() } catch (_: Exception) {}
                throw ce
            } catch (t: Throwable) {
                t.printStackTrace()
                try { outputFile.delete() } catch (_: Exception) {}
                _shrinkPdfUiState.value = ShrinkPdfUiState.Error(
                    "Shrink failed: ${t.localizedMessage ?: t.message ?: "Unknown error"}"
                )
            }
        }
    }
}


