package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private val TARGET_SIZE_KB = intPreferencesKey("target_size_kb")
    private val GOOGLE_EMAIL = stringPreferencesKey("google_email")
    private val DRIVE_FOLDER_ID = stringPreferencesKey("drive_folder_id")
    private val DRIVE_FOLDER_NAME = stringPreferencesKey("drive_folder_name")
    private val ENABLE_AI_ANALYSIS = androidx.datastore.preferences.core.booleanPreferencesKey("enable_ai_analysis")
    private val NAME_BEFORE_TYPE = androidx.datastore.preferences.core.booleanPreferencesKey("name_before_type")
    private val SHOW_CONFIRMATION = androidx.datastore.preferences.core.booleanPreferencesKey("show_confirmation")
    private val TARGET_SUBFOLDER = stringPreferencesKey("target_subfolder")
    private val AUTO_ENHANCE_ENABLED = androidx.datastore.preferences.core.booleanPreferencesKey("auto_enhance_enabled")
    private val USE_A4_FORMAT = androidx.datastore.preferences.core.booleanPreferencesKey("use_a4_format")
    private val IMAGE_FORMAT = stringPreferencesKey("image_format")
    private val COMPRESSION_CODEC = stringPreferencesKey("compression_codec")
    private val STORAGE_LIMIT_MB = intPreferencesKey("storage_limit_mb")
    private val BATCH_PAGES_PER_DOC = intPreferencesKey("batch_pages_per_doc")
    private val PASSPORT_TARGET_SIZE_KB = intPreferencesKey("passport_target_size_kb")
    private val PASSPORT_DRIVE_FOLDER_ID = stringPreferencesKey("passport_drive_folder_id")
    private val PASSPORT_DRIVE_FOLDER_NAME = stringPreferencesKey("passport_drive_folder_name")
    private val CUSTOM_SIZE_PRESETS_KB = stringPreferencesKey("custom_size_presets_kb")
    private val RECENT_TARGET_SIZES_KB = stringPreferencesKey("recent_target_sizes_kb")
    private val PORTAL_PROFILES_JSON = stringPreferencesKey("portal_profiles_json")
    private val ACTIVE_PORTAL_ID = stringPreferencesKey("active_portal_id")
    private val ACTIVE_PORTAL_RULE_ID = stringPreferencesKey("active_portal_rule_id")
    private val PRINT_DRIVE_FOLDER_ID = stringPreferencesKey("print_drive_folder_id")
    private val PRINT_DRIVE_FOLDER_NAME = stringPreferencesKey("print_drive_folder_name")
    private val STORAGE_BACKEND_MODE = stringPreferencesKey("storage_backend_mode")
    private val PC_SERVER_HOST = stringPreferencesKey("pc_server_host")
    private val PC_SERVER_PORT = intPreferencesKey("pc_server_port")
    private val PC_SERVER_USE_HTTPS = androidx.datastore.preferences.core.booleanPreferencesKey("pc_server_use_https")
    private val PC_SERVER_NAME = stringPreferencesKey("pc_server_name")
    private val PC_SERVER_ROOT_LABEL = stringPreferencesKey("pc_server_root_label")
    private val PC_SERVER_CERT_SHA256 = stringPreferencesKey("pc_server_cert_sha256")
    private val PC_SERVER_PAIRED = androidx.datastore.preferences.core.booleanPreferencesKey("pc_server_paired")
    private val PC_SERVER_PAIRED_AT = androidx.datastore.preferences.core.longPreferencesKey("pc_server_paired_at")
    private val PC_SERVER_ID = stringPreferencesKey("pc_server_id")
    private val PC_FOLDER_ID = stringPreferencesKey("pc_folder_id")
    private val PC_FOLDER_NAME = stringPreferencesKey("pc_folder_name")
    private val PC_PASSPORT_FOLDER_ID = stringPreferencesKey("pc_passport_folder_id")
    private val PC_PASSPORT_FOLDER_NAME = stringPreferencesKey("pc_passport_folder_name")
    private val PC_PRINT_FOLDER_ID = stringPreferencesKey("pc_print_folder_id")
    private val PC_PRINT_FOLDER_NAME = stringPreferencesKey("pc_print_folder_name")
    private val PREFERRED_MULTI_PAGE_LAYOUT = stringPreferencesKey("preferred_multi_page_layout")

    val customSizePresetsKb: Flow<List<Int>> = context.dataStore.data
        .map { preferences ->
            CompressionPresetSpec.parseStoredPresets(preferences[CUSTOM_SIZE_PRESETS_KB])
        }

    val recentTargetSizesKb: Flow<List<Int>> = context.dataStore.data
        .map { preferences ->
            val currentTarget = (preferences[TARGET_SIZE_KB] ?: 500)
                .coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
            val parsed = CompressionPresetSpec.parseRecentSizes(preferences[RECENT_TARGET_SIZES_KB])
            parsed.ifEmpty { listOf(currentTarget) }
        }

    val portalProfiles: Flow<List<PortalProfile>> = context.dataStore.data
        .map { preferences ->
            PortalPresetSpec.parseProfiles(preferences[PORTAL_PROFILES_JSON])
        }

    val activePortalId: Flow<String?> = context.dataStore.data
        .map { preferences -> preferences[ACTIVE_PORTAL_ID] }

    val activePortalRuleId: Flow<String?> = context.dataStore.data
        .map { preferences -> preferences[ACTIVE_PORTAL_RULE_ID] }

    val passportTargetSizeKb: Flow<Int> = context.dataStore.data
        .map { preferences ->
            preferences[PASSPORT_TARGET_SIZE_KB] ?: 0 // 0 = Max Quality (98%), >0 = Target KB limit persisted until changed
        }

    val passportDriveFolderId: Flow<String?> = context.dataStore.data
        .map { preferences ->
            preferences[PASSPORT_DRIVE_FOLDER_ID]
        }

    val passportDriveFolderName: Flow<String?> = context.dataStore.data
        .map { preferences ->
            preferences[PASSPORT_DRIVE_FOLDER_NAME]
        }

    val printDriveFolderId: Flow<String?> = context.dataStore.data
        .map { preferences ->
            preferences[PRINT_DRIVE_FOLDER_ID]
        }

    val printDriveFolderName: Flow<String?> = context.dataStore.data
        .map { preferences ->
            preferences[PRINT_DRIVE_FOLDER_NAME]
        }

    val storageBackendMode: Flow<StorageBackendMode> = context.dataStore.data
        .map { preferences ->
            StorageBackendMode.fromKey(preferences[STORAGE_BACKEND_MODE])
        }

    val localPcConfig: Flow<LocalPcServerConfig> = context.dataStore.data
        .map { preferences ->
            LocalPcServerConfig(
                host = preferences[PC_SERVER_HOST] ?: "",
                port = preferences[PC_SERVER_PORT] ?: LocalPcServerSpec.DEFAULT_PORT,
                useHttps = preferences[PC_SERVER_USE_HTTPS] ?: false,
                serverName = preferences[PC_SERVER_NAME] ?: "",
                rootLabel = preferences[PC_SERVER_ROOT_LABEL] ?: "PC Root",
                certFingerprintSha256 = preferences[PC_SERVER_CERT_SHA256] ?: "",
                isPaired = preferences[PC_SERVER_PAIRED] ?: false,
                pairedAtMillis = preferences[PC_SERVER_PAIRED_AT] ?: 0L,
                serverId = preferences[PC_SERVER_ID] ?: ""
            )
        }

    val preferredMultiPageLayout: Flow<MultiPageLayoutMode> = context.dataStore.data
        .map { preferences ->
            val raw = preferences[PREFERRED_MULTI_PAGE_LAYOUT]
            MultiPageLayoutMode.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: MultiPageLayoutMode.AUTO
        }

    val pcFolderId: Flow<String> = context.dataStore.data
        .map { preferences ->
            preferences[PC_FOLDER_ID] ?: LocalPcServerSpec.ROOT_FOLDER_ID
        }

    val pcFolderName: Flow<String> = context.dataStore.data
        .map { preferences ->
            preferences[PC_FOLDER_NAME] ?: (preferences[PC_SERVER_ROOT_LABEL] ?: "PC Root")
        }

    val pcPassportFolderId: Flow<String?> = context.dataStore.data
        .map { preferences -> preferences[PC_PASSPORT_FOLDER_ID] }

    val pcPassportFolderName: Flow<String?> = context.dataStore.data
        .map { preferences -> preferences[PC_PASSPORT_FOLDER_NAME] }

    val pcPrintFolderId: Flow<String?> = context.dataStore.data
        .map { preferences -> preferences[PC_PRINT_FOLDER_ID] }

    val pcPrintFolderName: Flow<String?> = context.dataStore.data
        .map { preferences -> preferences[PC_PRINT_FOLDER_NAME] }

    val batchPagesPerDoc: Flow<Int> = context.dataStore.data
        .map { preferences ->
            preferences[BATCH_PAGES_PER_DOC] ?: 2 // Default to 2 pages (Pair)
        }

    val storageLimitMb: Flow<Int> = context.dataStore.data
        .map { preferences ->
            preferences[STORAGE_LIMIT_MB] ?: 100 // Default to 100 MB
        }

    val imageFormat: Flow<String> = context.dataStore.data
        .map { preferences ->
            preferences[IMAGE_FORMAT] ?: "PDF" // Default to PDF output format for cyber cafe standard
        }

    val compressionCodec: Flow<String> = context.dataStore.data
        .map { preferences ->
            preferences[COMPRESSION_CODEC] ?: "WEBP" // Default to WEBP for superior lossless compression
        }

    val targetSizeKb: Flow<Int> = context.dataStore.data
        .map { preferences ->
            preferences[TARGET_SIZE_KB] ?: 500 // Default 500 KB
        }

    val autoEnhanceEnabled: Flow<Boolean> = context.dataStore.data
        .map { preferences ->
            preferences[AUTO_ENHANCE_ENABLED] ?: true // Default to true
        }

    val useA4Format: Flow<Boolean> = context.dataStore.data
        .map { preferences ->
            preferences[USE_A4_FORMAT] ?: true // Default to true
        }

    val enableAiAnalysis: Flow<Boolean> = context.dataStore.data
        .map { preferences ->
            preferences[ENABLE_AI_ANALYSIS] ?: true // Default to true
        }

    val showConfirmation: Flow<Boolean> = context.dataStore.data
        .map { preferences ->
            preferences[SHOW_CONFIRMATION] ?: true // Default to true
        }

    val nameBeforeType: Flow<Boolean> = context.dataStore.data
        .map { preferences ->
            preferences[NAME_BEFORE_TYPE] ?: true // Default to true (Name_Type)
        }

    val googleEmail: Flow<String?> = context.dataStore.data
        .map { preferences ->
            preferences[GOOGLE_EMAIL]
        }

    val driveFolderId: Flow<String> = context.dataStore.data
        .map { preferences ->
            preferences[DRIVE_FOLDER_ID] ?: "root"
        }

    val driveFolderName: Flow<String> = context.dataStore.data
        .map { preferences ->
            preferences[DRIVE_FOLDER_NAME] ?: "My Drive"
        }

    val targetSubfolder: Flow<String> = context.dataStore.data
        .map { preferences ->
            preferences[TARGET_SUBFOLDER] ?: ""
        }

    suspend fun setTargetSizeKb(size: Int) {
        val safeKb = size.coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
        context.dataStore.edit { preferences ->
            preferences[TARGET_SIZE_KB] = safeKb
            val existingRecent = CompressionPresetSpec.parseRecentSizes(preferences[RECENT_TARGET_SIZES_KB])
            val updatedRecent = CompressionPresetSpec.recordRecentSize(existingRecent, safeKb)
            preferences[RECENT_TARGET_SIZES_KB] = CompressionPresetSpec.serializeRecentSizes(updatedRecent)
        }
    }

    suspend fun recordRecentTargetSize(sizeKb: Int) {
        val safeKb = sizeKb.coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
        context.dataStore.edit { preferences ->
            val existingRecent = CompressionPresetSpec.parseRecentSizes(preferences[RECENT_TARGET_SIZES_KB])
            val updatedRecent = CompressionPresetSpec.recordRecentSize(existingRecent, safeKb)
            preferences[RECENT_TARGET_SIZES_KB] = CompressionPresetSpec.serializeRecentSizes(updatedRecent)
        }
    }

    suspend fun setAutoEnhanceEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[AUTO_ENHANCE_ENABLED] = enabled
        }
    }

    suspend fun setUseA4Format(use: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[USE_A4_FORMAT] = use
        }
    }

    suspend fun setEnableAiAnalysis(enable: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[ENABLE_AI_ANALYSIS] = enable
        }
    }

    suspend fun setShowConfirmation(show: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[SHOW_CONFIRMATION] = show
        }
    }

    suspend fun setNameBeforeType(nameBefore: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[NAME_BEFORE_TYPE] = nameBefore
        }
    }

    suspend fun setGoogleEmail(email: String?) {
        context.dataStore.edit { preferences ->
            if (email == null) {
                preferences.remove(GOOGLE_EMAIL)
            } else {
                preferences[GOOGLE_EMAIL] = email
            }
        }
    }

    suspend fun setDriveFolder(id: String, name: String) {
        context.dataStore.edit { preferences ->
            preferences[DRIVE_FOLDER_ID] = id
            preferences[DRIVE_FOLDER_NAME] = name
        }
    }

    suspend fun setTargetSubfolder(subfolder: String) {
        context.dataStore.edit { preferences ->
            preferences[TARGET_SUBFOLDER] = subfolder
        }
    }

    suspend fun setImageFormat(format: String) {
        context.dataStore.edit { preferences ->
            preferences[IMAGE_FORMAT] = format
        }
    }

    suspend fun setCompressionCodec(codec: String) {
        context.dataStore.edit { preferences ->
            preferences[COMPRESSION_CODEC] = codec
        }
    }

    suspend fun setStorageLimitMb(limitMb: Int) {
        context.dataStore.edit { preferences ->
            preferences[STORAGE_LIMIT_MB] = limitMb
        }
    }

    suspend fun setBatchPagesPerDoc(pages: Int) {
        context.dataStore.edit { preferences ->
            preferences[BATCH_PAGES_PER_DOC] = pages.coerceAtLeast(1)
        }
    }

    suspend fun setPassportTargetSizeKb(sizeKb: Int) {
        context.dataStore.edit { preferences ->
            preferences[PASSPORT_TARGET_SIZE_KB] = if (sizeKb <= 0) 0 else sizeKb.coerceIn(10, 5000)
        }
    }

    suspend fun setPassportDriveFolder(id: String, name: String) {
        context.dataStore.edit { preferences ->
            preferences[PASSPORT_DRIVE_FOLDER_ID] = id.ifBlank { "root" }
            preferences[PASSPORT_DRIVE_FOLDER_NAME] = name.ifBlank { "My Drive" }
        }
    }

    suspend fun clearPassportDriveFolder() {
        context.dataStore.edit { preferences ->
            preferences.remove(PASSPORT_DRIVE_FOLDER_ID)
            preferences.remove(PASSPORT_DRIVE_FOLDER_NAME)
        }
    }

    suspend fun setPrintDriveFolder(id: String, name: String) {
        context.dataStore.edit { preferences ->
            preferences[PRINT_DRIVE_FOLDER_ID] = id.ifBlank { "root" }
            preferences[PRINT_DRIVE_FOLDER_NAME] = name.ifBlank { "My Drive" }
        }
    }

    suspend fun clearPrintDriveFolder() {
        context.dataStore.edit { preferences ->
            preferences.remove(PRINT_DRIVE_FOLDER_ID)
            preferences.remove(PRINT_DRIVE_FOLDER_NAME)
        }
    }

    suspend fun setStorageBackendMode(mode: StorageBackendMode) {
        context.dataStore.edit { preferences ->
            preferences[STORAGE_BACKEND_MODE] = mode.storageKey
        }
    }

    suspend fun setPreferredMultiPageLayout(mode: MultiPageLayoutMode) {
        context.dataStore.edit { preferences ->
            preferences[PREFERRED_MULTI_PAGE_LAYOUT] = mode.name
        }
    }

    suspend fun saveLocalPcConfig(config: LocalPcServerConfig) {
        context.dataStore.edit { preferences ->
            preferences[PC_SERVER_HOST] = config.host.trim()
            preferences[PC_SERVER_PORT] = config.port
            preferences[PC_SERVER_USE_HTTPS] = config.useHttps
            preferences[PC_SERVER_NAME] = config.serverName.trim()
            preferences[PC_SERVER_ROOT_LABEL] = config.rootLabel.trim().ifEmpty { "PC Root" }
            preferences[PC_SERVER_CERT_SHA256] = config.certFingerprintSha256.trim()
            preferences[PC_SERVER_PAIRED] = config.isPaired
            preferences[PC_SERVER_PAIRED_AT] = config.pairedAtMillis
            preferences[PC_SERVER_ID] = config.serverId.trim()
        }
    }

    suspend fun clearLocalPcPairing() {
        context.dataStore.edit { preferences ->
            preferences[PC_SERVER_PAIRED] = false
            preferences[PC_SERVER_PAIRED_AT] = 0L
            preferences[PC_SERVER_CERT_SHA256] = ""
            preferences[PC_SERVER_ID] = ""
            preferences.remove(PC_FOLDER_ID)
            preferences.remove(PC_FOLDER_NAME)
            preferences.remove(PC_PASSPORT_FOLDER_ID)
            preferences.remove(PC_PASSPORT_FOLDER_NAME)
            preferences.remove(PC_PRINT_FOLDER_ID)
            preferences.remove(PC_PRINT_FOLDER_NAME)
            if (StorageBackendMode.fromKey(preferences[STORAGE_BACKEND_MODE]) == StorageBackendMode.LOCAL_PC) {
                preferences[STORAGE_BACKEND_MODE] = StorageBackendMode.GOOGLE_DRIVE.storageKey
            }
        }
    }

    suspend fun setPcFolder(id: String, name: String) {
        val safeId = LocalPcServerSpec.sanitizeRelativePath(id) ?: LocalPcServerSpec.ROOT_FOLDER_ID
        context.dataStore.edit { preferences ->
            preferences[PC_FOLDER_ID] = safeId
            preferences[PC_FOLDER_NAME] = name.trim().ifEmpty { "PC Root" }
        }
    }

    suspend fun setPcPassportFolder(id: String, name: String) {
        val safeId = LocalPcServerSpec.sanitizeRelativePath(id) ?: LocalPcServerSpec.ROOT_FOLDER_ID
        context.dataStore.edit { preferences ->
            preferences[PC_PASSPORT_FOLDER_ID] = safeId
            preferences[PC_PASSPORT_FOLDER_NAME] = name.trim().ifEmpty { "PC Root" }
        }
    }

    suspend fun clearPcPassportFolder() {
        context.dataStore.edit { preferences ->
            preferences.remove(PC_PASSPORT_FOLDER_ID)
            preferences.remove(PC_PASSPORT_FOLDER_NAME)
        }
    }

    suspend fun setPcPrintFolder(id: String, name: String) {
        val safeId = LocalPcServerSpec.sanitizeRelativePath(id) ?: LocalPcServerSpec.ROOT_FOLDER_ID
        context.dataStore.edit { preferences ->
            preferences[PC_PRINT_FOLDER_ID] = safeId
            preferences[PC_PRINT_FOLDER_NAME] = name.trim().ifEmpty { "PC Root" }
        }
    }

    suspend fun clearPcPrintFolder() {
        context.dataStore.edit { preferences ->
            preferences.remove(PC_PRINT_FOLDER_ID)
            preferences.remove(PC_PRINT_FOLDER_NAME)
        }
    }

    suspend fun addCustomSizePreset(sizeKb: Int): PresetMutationResult {
        var result = PresetMutationResult(
            presets = CompressionPresetSpec.DEFAULT_PRESETS_KB,
            status = PresetMutationStatus.SUCCESS
        )
        context.dataStore.edit { preferences ->
            val current = CompressionPresetSpec.parseStoredPresets(preferences[CUSTOM_SIZE_PRESETS_KB])
            result = CompressionPresetSpec.addPreset(current, sizeKb)
            if (result.status == PresetMutationStatus.SUCCESS) {
                preferences[CUSTOM_SIZE_PRESETS_KB] = CompressionPresetSpec.serializePresets(result.presets)
            }
        }
        return result
    }

    suspend fun removeCustomSizePreset(sizeKb: Int): PresetMutationResult {
        var result = PresetMutationResult(
            presets = CompressionPresetSpec.DEFAULT_PRESETS_KB,
            status = PresetMutationStatus.SUCCESS
        )
        context.dataStore.edit { preferences ->
            val current = CompressionPresetSpec.parseStoredPresets(preferences[CUSTOM_SIZE_PRESETS_KB])
            result = CompressionPresetSpec.removePreset(current, sizeKb)
            if (result.status == PresetMutationStatus.SUCCESS) {
                preferences[CUSTOM_SIZE_PRESETS_KB] = CompressionPresetSpec.serializePresets(result.presets)
            }
        }
        return result
    }

    suspend fun replaceCustomSizePreset(oldKb: Int, newKb: Int): PresetMutationResult {
        var result = PresetMutationResult(
            presets = CompressionPresetSpec.DEFAULT_PRESETS_KB,
            status = PresetMutationStatus.SUCCESS
        )
        context.dataStore.edit { preferences ->
            val current = CompressionPresetSpec.parseStoredPresets(preferences[CUSTOM_SIZE_PRESETS_KB])
            result = CompressionPresetSpec.replacePreset(current, oldKb, newKb)
            if (result.status == PresetMutationStatus.SUCCESS) {
                preferences[CUSTOM_SIZE_PRESETS_KB] = CompressionPresetSpec.serializePresets(result.presets)
            }
        }
        return result
    }

    suspend fun resetCustomSizePresets() {
        context.dataStore.edit { preferences ->
            preferences.remove(CUSTOM_SIZE_PRESETS_KB)
        }
    }

    suspend fun setActivePortalSelection(portalId: String?, ruleId: String?) {
        context.dataStore.edit { preferences ->
            if (portalId.isNullOrBlank()) {
                preferences.remove(ACTIVE_PORTAL_ID)
            } else {
                preferences[ACTIVE_PORTAL_ID] = portalId
            }
            if (ruleId.isNullOrBlank()) {
                preferences.remove(ACTIVE_PORTAL_RULE_ID)
            } else {
                preferences[ACTIVE_PORTAL_RULE_ID] = ruleId
            }
        }
    }

    suspend fun addPortalProfile(portalName: String): PortalPresetMutationResult {
        var result = PortalPresetMutationResult(emptyList(), PortalPresetMutationStatus.NOT_FOUND)
        context.dataStore.edit { preferences ->
            val current = PortalPresetSpec.parseProfiles(preferences[PORTAL_PROFILES_JSON])
            result = PortalPresetSpec.addPortal(current, portalName)
            if (result.status == PortalPresetMutationStatus.SUCCESS) {
                preferences[PORTAL_PROFILES_JSON] = PortalPresetSpec.serializeProfiles(result.profiles)
            }
        }
        return result
    }

    suspend fun renamePortalProfile(portalId: String, newName: String): PortalPresetMutationResult {
        var result = PortalPresetMutationResult(emptyList(), PortalPresetMutationStatus.NOT_FOUND)
        context.dataStore.edit { preferences ->
            val current = PortalPresetSpec.parseProfiles(preferences[PORTAL_PROFILES_JSON])
            result = PortalPresetSpec.renamePortal(current, portalId, newName)
            if (result.status == PortalPresetMutationStatus.SUCCESS) {
                preferences[PORTAL_PROFILES_JSON] = PortalPresetSpec.serializeProfiles(result.profiles)
            }
        }
        return result
    }

    suspend fun removePortalProfile(portalId: String): PortalPresetMutationResult {
        var result = PortalPresetMutationResult(emptyList(), PortalPresetMutationStatus.NOT_FOUND)
        context.dataStore.edit { preferences ->
            val current = PortalPresetSpec.parseProfiles(preferences[PORTAL_PROFILES_JSON])
            result = PortalPresetSpec.removePortal(current, portalId)
            if (result.status == PortalPresetMutationStatus.SUCCESS) {
                preferences[PORTAL_PROFILES_JSON] = PortalPresetSpec.serializeProfiles(result.profiles)
                if (preferences[ACTIVE_PORTAL_ID] == portalId) {
                    preferences.remove(ACTIVE_PORTAL_ID)
                    preferences.remove(ACTIVE_PORTAL_RULE_ID)
                }
            }
        }
        return result
    }

    suspend fun upsertPortalDocumentRule(
        portalId: String,
        ruleId: String?,
        docName: String,
        targetKb: Int,
        format: PortalRuleFormat
    ): PortalPresetMutationResult {
        var result = PortalPresetMutationResult(emptyList(), PortalPresetMutationStatus.NOT_FOUND)
        context.dataStore.edit { preferences ->
            val current = PortalPresetSpec.parseProfiles(preferences[PORTAL_PROFILES_JSON])
            result = PortalPresetSpec.upsertDocumentRule(
                current = current,
                portalId = portalId,
                ruleId = ruleId,
                docName = docName,
                targetKb = targetKb,
                format = format
            )
            if (result.status == PortalPresetMutationStatus.SUCCESS) {
                preferences[PORTAL_PROFILES_JSON] = PortalPresetSpec.serializeProfiles(result.profiles)
            }
        }
        return result
    }

    suspend fun removePortalDocumentRule(portalId: String, ruleId: String): PortalPresetMutationResult {
        var result = PortalPresetMutationResult(emptyList(), PortalPresetMutationStatus.NOT_FOUND)
        context.dataStore.edit { preferences ->
            val current = PortalPresetSpec.parseProfiles(preferences[PORTAL_PROFILES_JSON])
            result = PortalPresetSpec.removeDocumentRule(current, portalId, ruleId)
            if (result.status == PortalPresetMutationStatus.SUCCESS) {
                preferences[PORTAL_PROFILES_JSON] = PortalPresetSpec.serializeProfiles(result.profiles)
                if (preferences[ACTIVE_PORTAL_RULE_ID] == ruleId) {
                    preferences.remove(ACTIVE_PORTAL_RULE_ID)
                }
            }
        }
        return result
    }

    suspend fun loadStarterEDistrictPortal(): PortalPresetMutationResult {
        var result = PortalPresetMutationResult(emptyList(), PortalPresetMutationStatus.NOT_FOUND)
        context.dataStore.edit { preferences ->
            val current = PortalPresetSpec.parseProfiles(preferences[PORTAL_PROFILES_JSON])
            result = PortalPresetSpec.addStarterEDistrictProfile(current)
            if (result.status == PortalPresetMutationStatus.SUCCESS) {
                preferences[PORTAL_PROFILES_JSON] = PortalPresetSpec.serializeProfiles(result.profiles)
            }
        }
        return result
    }
}

