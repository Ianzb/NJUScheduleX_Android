// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.content.edit
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal const val BACKGROUND_PREFS = "app_background"
internal const val WEBDAV_PREFS = "webdav_settings"

internal fun Context.imageSource(uri: Uri): ImageDecoder.Source =
    if (uri.scheme == "file") ImageDecoder.createSource(File(requireNotNull(uri.path)))
    else ImageDecoder.createSource(contentResolver, uri)

internal data class BackupPreferences(
    val background: BackupBackground,
    val displayName: String,
    val avatar: String?,
    val backend: AdvancedBackend,
    val resident: Boolean,
    val handoff: Boolean,
    val webDavAddress: String,
    val webDavDirectory: String,
    val webDavUsername: String,
    val ruleModel: RuleModelConfig? = null,
) {
    fun encode() = JSONObject().apply {
        put("background", JSONObject().apply {
            put("image", background.image)
            put("opacity", background.opacity)
            put("blur", background.blur)
            put("panelOpacity", background.panelOpacity)
            put("cardOpacity", background.cardOpacity)
        })
        put("displayName", displayName)
        put("avatar", avatar)
        put("advancedBackend", backend.name)
        put("resident", resident)
        put("handoff", handoff)
        put("webDavAddress", webDavAddress)
        put("webDavDirectory", webDavDirectory)
        put("webDavUsername", webDavUsername)
        ruleModel?.let { put("ruleModel", it.encode()) }
    }

    // Prepare the assets before changing the database or preferences.
    fun prepareRestore(context: Context): () -> Unit {
        val backgroundUri = restoreImage(context, background.image)
        val avatarUri = restoreImage(context, avatar)
        return {
            context.getSharedPreferences(BACKGROUND_PREFS, Context.MODE_PRIVATE).edit {
                putString("image", backgroundUri)
                putInt("opacity", background.opacity)
                putInt("blur", background.blur)
                putInt("panelOpacity", background.panelOpacity)
                putInt("cardOpacity", background.cardOpacity)
            }
            context.getSharedPreferences(CAMPUS_PROFILE_PREFS, Context.MODE_PRIVATE).edit {
                putString(CAMPUS_DISPLAY_NAME, displayName)
                putString(CAMPUS_AVATAR, avatarUri)
            }
            context.advancedPreferences().edit {
                putString(ADVANCED_BACKEND, backend.name)
                putBoolean(ADVANCED_RESIDENT, resident)
                putBoolean(ADVANCED_HANDOFF, handoff)
            }
            ruleModel?.save(context)
            context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE).let { prefs ->
                val sameAccount = prefs.getString("folder", "").orEmpty() == webDavAddress &&
                    prefs.getString("username", "").orEmpty() == webDavUsername
                prefs.edit {
                    putString("folder", webDavAddress)
                    putString("directory", webDavDirectory)
                    putString("username", webDavUsername)
                    if (!sameAccount) remove("encrypted_password")
                }
            }
        }
    }

    companion object {
        fun read(context: Context): BackupPreferences {
            val prefs = context.getSharedPreferences(BACKGROUND_PREFS, Context.MODE_PRIVATE)
            val profile = context.getSharedPreferences(CAMPUS_PROFILE_PREFS, Context.MODE_PRIVATE)
            val advanced = context.advancedPreferences()
            val dav = context.getSharedPreferences(WEBDAV_PREFS, Context.MODE_PRIVATE)
            val panelOpacity = prefs.getInt("panelOpacity", 60)
            return BackupPreferences(
                BackupBackground(archiveImage(context, prefs.getString("image", null), 1440),
                    prefs.getInt("opacity", 45), prefs.getInt("blur", 8), panelOpacity,
                    prefs.getInt("cardOpacity", panelOpacity)),
                profile.getString(CAMPUS_DISPLAY_NAME, "").orEmpty(),
                archiveImage(context, profile.getString(CAMPUS_AVATAR, null), 288),
                AdvancedBackend.entries.firstOrNull { it.name == advanced.getString(ADVANCED_BACKEND, null) }
                    ?: AdvancedBackend.None,
                advanced.getBoolean(ADVANCED_RESIDENT, false), advanced.getBoolean(ADVANCED_HANDOFF, false),
                dav.getString("folder", "").orEmpty(), dav.getString("directory", "").orEmpty(),
                dav.getString("username", "").orEmpty(), context.ruleModelConfig(),
            )
        }

        fun decode(value: JSONObject): BackupPreferences {
            val background = value.getJSONObject("background")
            val address = value.getString("webDavAddress")
            val directory = value.getString("webDavDirectory")
            if (address.isNotBlank()) settingsBackupUri(address, directory)
            return BackupPreferences(
                BackupBackground(background.image("image"), background.getInt("opacity").also { require(it in 0..100) },
                    background.getInt("blur").also { require(it in 0..24) },
                    background.getInt("panelOpacity").also { require(it in 35..100) },
                    background.getInt("cardOpacity").also { require(it in 0..100) }),
                value.getString("displayName"), value.image("avatar"),
                AdvancedBackend.valueOf(value.getString("advancedBackend")),
                value.getBoolean("resident"), value.getBoolean("handoff"),
                address, directory, value.getString("webDavUsername"),
                value.optJSONObject("ruleModel")?.let(RuleModelConfig::decode),
            )
        }

        private fun JSONObject.image(key: String) = if (isNull(key)) null else getString(key)
    }
}

internal data class BackupBackground(
    val image: String?, val opacity: Int, val blur: Int, val panelOpacity: Int, val cardOpacity: Int,
)

private fun archiveImage(context: Context, uri: String?, maxSide: Int): String? {
    if (uri.isNullOrBlank()) return null
    val bitmap = ImageDecoder.decodeBitmap(context.imageSource(Uri.parse(uri))) { decoder, info, _ ->
        val size = info.size
        val scale = (maxOf(size.width, size.height).toFloat() / maxSide).coerceAtLeast(1f)
        decoder.setTargetSize((size.width / scale).toInt().coerceAtLeast(1), (size.height / scale).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    return try {
        val buffer = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, buffer))
        Base64.getEncoder().encodeToString(buffer.toByteArray())
    } finally {
        bitmap.recycle()
    }
}

private fun restoreImage(context: Context, image: String?): String? {
    if (image == null) return null
    val bytes = Base64.getDecoder().decode(image)
    require(bytes.size in 1..3 * 1024 * 1024)
    ImageDecoder.decodeDrawable(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))) { _, info, _ ->
        require(info.size.width in 1..1440 && info.size.height in 1..1440)
    }
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    val folder = File(context.filesDir, "backup-images")
    check(folder.isDirectory || folder.mkdirs())
    val file = File(folder, "$digest.webp")
    android.util.AtomicFile(file).let { atomic ->
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            atomic.failWrite(stream)
            throw error
        }
    }
    return Uri.fromFile(file).toString()
}

internal suspend fun ScheduleRepository.fullBackup(context: Context, options: AppOptions, activeId: Long?): BackupFile =
    withContext(Dispatchers.IO) {
        exportBackup(options, activeId) { SchoolSync.enabled(context, it) }
            .copy(preferences = BackupPreferences.read(context))
    }

internal suspend fun ScheduleRepository.applyBackup(
    context: Context, file: BackupFile, settings: Boolean, timetables: Boolean,
): RestoreResult? = withContext(Dispatchers.IO) {
    val applyPreferences = file.preferences?.takeIf { settings }?.prepareRestore(context)
    val result = if (timetables) restoreBackup(file) else null
    applyPreferences?.invoke()
    if (applyPreferences != null) {
        AutomationRecovery.updateJob(context)
        if (context.advancedPreferences().getBoolean(ADVANCED_RESIDENT, false)) AutomationService.startIfEnabled(context)
        else context.stopService(Intent(context, AutomationService::class.java))
    }
    result?.let { SchoolSync.restoreOptions(context, it.syncedTables) }
    result
}
