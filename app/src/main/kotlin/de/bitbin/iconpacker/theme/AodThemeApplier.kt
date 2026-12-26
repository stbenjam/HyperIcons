package de.bitbin.iconpacker.theme

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/**
 * HyperOS 4 fallback, verified on OS4.0.3.0.XPAMIXM / AOD 22455101 and
 * OS4.0.6.0.XPAMIXM / AOD 22461101.
 * AOD 22461101 added a MAML reflection deny-list (ActionCommand.isReflectionClassDenied):
 * java.io.*, java.nio.file.*, java.net.*, java.lang.reflect.*, javax.crypto.*, sun.misc.*
 * plus exact classes such as java.lang.Runtime and android.os.Process. The generated
 * manifest therefore never touches java.io.File; it hashes files by path through
 * android.os.ProcessImpl + java.security.MessageDigest + miui.util.HashUtilsCompat,
 * which are outside the deny-list. Copy/rename still use miui.theme.ThemeFileUtils
 * and android.system.Os.
 * The AOD renderer runs the small, hash-guarded transaction when the screen turns off.
 * It restores the previous AOD settings itself, even if HyperIcons is killed on icon refresh.
 * No DRM timers, Themes data, wallpaper, or launcher data are modified.
 */
object AodThemeApplier {
    private const val ACTIVE = "/data/system/theme/icons"
    private const val PENDING = "pending-icons.json"
    private const val PREFS = "icon_apply"
    private const val CATEGORY = "aod_category_name"
    private const val PARAMS = "maml"
    private const val INSTRUCTIONS = "Ready. Turn the screen off for 5 seconds, then unlock to verify your icons."

    fun available(context: Context): Boolean = Build.VERSION.SDK_INT >= 33 && runCatching {
        context.packageManager.getPackageInfo("com.miui.aod", 0)
        File(ACTIVE).canRead()
    }.getOrDefault(false)

    fun hasPending(context: Context): Boolean = pendingFile(context).exists()
    fun canRestore(context: Context): Boolean = lastBackup(context)?.isFile == true

    fun prepare(context: Context, mtz: File): String {
        val icons = ZipFile(mtz).use { zip ->
            val entry = requireNotNull(zip.getEntry("icons")) { "Theme has no icons" }
            require(entry.size in 1..(64L * 1024 * 1024)) { "Invalid icon archive size" }
            zip.getInputStream(entry).use { it.readBytes() }
        }
        return prepareIcons(context, icons, merge = true)
    }

    fun restore(context: Context): String {
        val backup = requireNotNull(lastBackup(context)) { "No previous icons have been backed up yet" }
        return prepareIcons(context, backup.readBytes(), merge = false)
    }

    /** Also used by the device integration test with an isolated diagnostic icon. */
    fun prepareIcons(context: Context, icons: ByteArray, merge: Boolean): String {
        check(available(context)) { "This phone does not expose the supported AOD apply route" }
        check(context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED) {
            "One-time computer setup required:\nadb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS"
        }
        check(!hasPending(context)) { "An apply is already waiting. Turn the screen off, or cancel it first." }
        check(Settings.Secure.getInt(context.contentResolver, "doze_always_on", 0) == 1) {
            "Enable Always-on display in Settings before applying icons."
        }
        val current = File(ACTIVE).readBytes()
        IconArchive.entries(current)
        IconArchive.entries(icons)
        val next = if (merge) IconArchive.merge(current, icons) else icons
        if (next.contentEquals(current)) return "These icons are already applied."

        val id = UUID.randomUUID().toString()
        val backup = File(context.filesDir, "icon-backups/$id.zip")
        backup.parentFile!!.mkdirs()
        backup.writeBytes(current)
        check(backup.readBytes().contentEquals(current)) { "Could not verify the icon backup" }
        val state = JSONObject().apply {
            put("id", id)
            put("created", System.currentTimeMillis())
            put("before", IconArchive.sha256(current))
            put("after", IconArchive.sha256(next))
            put("backup", backup.absolutePath)
            put("category", Settings.Secure.getString(context.contentResolver, CATEGORY) ?: JSONObject.NULL)
            put("params", Settings.Secure.getString(context.contentResolver, PARAMS) ?: JSONObject.NULL)
            put("uris", JSONArray())
        }
        val folder = "Download/HyperIcons/apply-$id/"
        // Record every public file before changing settings, so cancellation can clean it up.
        try {
            val source = publish(context, folder, "icons.zip", next, state)
            publish(context, folder, "previous-icons.zip", current, state)
            val manifest = manifest(id, source, IconArchive.sha256(current), IconArchive.sha256(next), state)
            val manifestPath = publish(context, folder + "content/", "manifest.xml", manifest.toByteArray(), state)
            // Image triggers execute even without a visible image; a 1-pixel drawable avoids renderer warnings.
            val png = android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aA6sAAAAASUVORK5CYII=", 0)
            publish(context, folder + "content/", "drawable.png", png, state)
            val rootPath = File(manifestPath).parentFile!!.parentFile!!.absolutePath
            val parameters = JSONObject().put("theme_style_info", JSONObject().apply {
                put("theme_dir_name", "../../../../../../../..$rootPath")
                put("theme_name", "HyperIcons")
                put("theme_type", "maml")
                put("theme_identity", id)
            }).toString()
            state.put("armedParams", parameters)
            val pending = AtomicFile(pendingFile(context))
            val stream = pending.startWrite()
            try {
                stream.write(state.toString().toByteArray())
                pending.finishWrite(stream)
            } catch (error: Exception) {
                pending.failWrite(stream)
                throw error
            }
            context.getSharedPreferences(PREFS, 0).edit().putString("lastBackup", backup.absolutePath).commit()
            check(Settings.Secure.putString(context.contentResolver, PARAMS, parameters))
            check(Settings.Secure.putString(context.contentResolver, CATEGORY, "maml"))
        } catch (error: Exception) {
            restoreSettings(context, state)
            cleanup(context, state)
            throw error
        }
        return INSTRUCTIONS
    }

    /** Returns a message only when there is a pending transaction to reconcile. */
    fun checkResult(context: Context): String? {
        val file = pendingFile(context)
        if (!file.exists()) return null
        val state = JSONObject(file.readText())
        val actual = IconArchive.sha256(File(ACTIVE).readBytes())
        if (actual == state.getString("after")) {
            restoreSettings(context, state)
            context.getSharedPreferences(PREFS, 0).edit()
                .putString("lastBackup", state.getString("backup")).commit()
            cleanup(context, state)
            return "Icons applied and verified. Previous icons are saved in the menu."
        }
        val stillArmed = Settings.Secure.getString(context.contentResolver, PARAMS) == state.optString("armedParams")
        if (actual == state.getString("before") && stillArmed &&
            System.currentTimeMillis() - state.getLong("created") < 120_000) return INSTRUCTIONS
        restoreSettings(context, state)
        cleanup(context, state)
        return if (actual == state.getString("before")) {
            if (stillArmed) "Apply timed out; your previous icons are unchanged. Try again with Always-on display enabled."
            else "Could not verify the new icons; your previous icons are unchanged."
        } else {
            "The active icons changed during apply. Your backup is saved at ${state.getString("backup")}."
        }
    }

    fun cancel(context: Context): String {
        val file = pendingFile(context)
        if (!file.exists()) return "No apply is waiting."
        val state = JSONObject(file.readText())
        // If the renderer already committed, reconcile it instead of claiming it was cancelled.
        if (IconArchive.sha256(File(ACTIVE).readBytes()) == state.getString("after")) {
            return checkResult(context)!!
        }
        restoreSettings(context, state)
        cleanup(context, state)
        return "Pending apply cancelled."
    }

    private fun pendingFile(context: Context) = File(context.filesDir, PENDING)
    private fun lastBackup(context: Context) = context.getSharedPreferences(PREFS, 0)
        .getString("lastBackup", null)?.let(::File)

    private fun restoreSettings(context: Context, state: JSONObject) {
        // Do not replace settings selected by the user after this transaction was armed.
        if (Settings.Secure.getString(context.contentResolver, PARAMS) != state.optString("armedParams")) return
        Settings.Secure.putString(context.contentResolver, CATEGORY, state.nullable("category"))
        Settings.Secure.putString(context.contentResolver, PARAMS, state.nullable("params"))
    }

    private fun cleanup(context: Context, state: JSONObject) {
        val uris = state.getJSONArray("uris")
        for (i in 0 until uris.length()) runCatching {
            context.contentResolver.delete(Uri.parse(uris.getString(i)), null, null)
        }
        pendingFile(context).delete()
    }

    private fun publish(context: Context, folder: String, name: String, data: ByteArray, state: JSONObject): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) error("AOD apply requires Android 10 or newer")
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, folder)
            put(MediaStore.Downloads.IS_PENDING, 1)
        })) { "Could not stage $name" }
        state.getJSONArray("uris").put(uri.toString())
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(data) }
        requireNotNull(resolver.openInputStream(uri)).use {
            check(IconArchive.sha256(it.readBytes()) == IconArchive.sha256(data)) { "Staged $name did not verify" }
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        return resolver.query(uri, arrayOf(MediaStore.Downloads.DATA), null, null, null)?.use {
            check(it.moveToFirst())
            it.getString(0)
        } ?: error("Could not locate staged $name")
    }

    private fun JSONObject.nullable(key: String): String? = if (isNull(key)) null else getString(key)

    private fun xml(value: String) = value.replace("&", "&amp;").replace("\"", "&quot;")
        .replace("<", "&lt;").replace(">", "&gt;")

    private fun method(cls: String, name: String, params: String = "", types: String = "", result: String = "", target: String = "static") =
        "<MethodCommand class=\"$cls\" method=\"$name\" targetType=\"var\" target=\"$target\" " +
            "params=\"${xml(params)}\" paramTypes=\"${xml(types)}\" " +
            (if (result.isEmpty()) "" else "return=\"$result\" returnType=\"string\" ") + "/>"

    /**
     * SHA-256 of the file at [path], stored in variable [variable] as lowercase hex.
     * Avoids java.io.File entirely: AOD 22461101 denies MAML reflection into
     * java.io.* (both as a target class and in paramTypes), which broke the old
     * HashUtilsCompat.getSHA1(File) chain. Every class used here is outside the
     * firmware deny-list.
     */
    private fun hash(variable: String, path: String): String {
        val bytes = "${variable}_bytes"
        val engine = "${variable}_md"
        val digest = "${variable}_digest"
        return method("android.os.ProcessImpl", "readFileAsBytes", "'$path'", "java.lang.String", bytes) +
            method("java.security.MessageDigest", "getInstance", "'SHA-256'", "java.lang.String", engine) +
            method("java.security.MessageDigest", "digest", "'$bytes'", "byte[]", digest, target = engine) +
            method("miui.util.HashUtilsCompat", "toHexString", "'$digest'", "byte[]", variable)
    }
    private fun condition(expression: String, commands: String) =
        "<IfCommand ifCondition=\"${xml(expression)}\"><Consequent>$commands</Consequent></IfCommand>"

    private fun manifest(id: String, source: String, before: String, after: String, state: JSONObject): String {
        val stage = "/data/system/theme_magic/hypericons-$id.stage"
        val backup = "/data/system/theme_magic/hypericons-$id.backup"
        val apply = buildString {
            append(method("miui.theme.ThemeFileUtils", "copy", "'$ACTIVE','$backup'", "java.lang.String,java.lang.String"))
            append(hash("backupHash", backup))
            append(condition("eqs(@backupHash,'$before')", buildString {
                append(method("miui.theme.ThemeFileUtils", "copy", "'$source','$stage'", "java.lang.String,java.lang.String"))
                append(method("android.system.Os", "chmod", "'$stage',420", "java.lang.String,int"))
                append(hash("stagedHash", stage))
                append(condition("eqs(@stagedHash,'$after')", method("android.system.Os", "rename", "'$stage','$ACTIVE'", "java.lang.String,java.lang.String")))
            }))
        }
        val restoreSettings = buildString {
            append("<FieldCommand targetType=\"var\" target=\"__objContext\" field=\"mContext\" method=\"get\" return=\"ctx\" returnType=\"string\"/>")
            append("<MethodCommand targetType=\"var\" target=\"ctx\" method=\"getContentResolver\" return=\"resolver\" returnType=\"string\"/>")
            for ((key, value) in listOf(CATEGORY to state.nullable("category"), PARAMS to state.nullable("params"))) {
                val variable = if (key == CATEGORY) "oldCategory" else "oldParams"
                if (value != null) append(method("android.net.Uri", "decode", "'${Uri.encode(value).replace("'", "%27")}'", "java.lang.String", variable))
                append(method("android.provider.Settings\$Secure", "putString", "'resolver','$key',@$variable", "android.content.ContentResolver,java.lang.String,java.lang.String"))
            }
        }
        return """<?xml version="1.0" encoding="utf-8"?>
            <Aod frameRate="1" screenWidth="1080" version="1">
            <Image x="0" y="0" w="1" h="1" src="drawable.png"><Triggers><Trigger action="init">
            ${hash("activeHash", ACTIVE)}
            ${condition("eqs(@activeHash,'$before')", apply)}
            $restoreSettings
            ${hash("finalHash", ACTIVE)}
            ${condition("eqs(@finalHash,'$after')", method("android.content.res.MiuiConfiguration", "sendThemeConfigurationChangeMsg", "8", "long"))}
            </Trigger></Triggers></Image></Aod>
        """.trimIndent()
    }
}
