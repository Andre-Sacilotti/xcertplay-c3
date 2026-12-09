package com.shilapi.xcertplay.car

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The USB stick as the car's only link to the PC. Once the user allows access to the stick, every
 * time it is plugged in the app saves its log, the OBD recordings and the car data in
 * `xcertplay-logs/`, and offers to install a `carplay-NOVO*.apk` that differs from the running
 * build. The head unit has no root, so installing goes through the system installer's prompt.
 *
 * Access is a persisted Storage Access Framework grant on the stick's root: the stick keeps its
 * volume id, so the grant survives unplugging. Everything here runs on one worker thread.
 */
class UsbStickSync(
    context: Context,
    private val log: (String) -> Unit,
    /** Writes the app log and the car data, without the OBD recordings (those are copied as files). */
    private val writeLog: (OutputStream) -> Unit,
    private val recordings: () -> List<File>,
    /** The readable car report (`carro.txt`), saved when a survey finishes; null before one ran. */
    private val report: () -> File? = { null },
    /** Car data copied to `backup/` on the stick at each sync, replacing the previous copy. */
    private val backup: () -> List<File> = { emptyList() },
    /**
     * More folders of files, by their folder name on the stick (`marcas`, `viagens`), copied like
     * the OBD recordings: a file already there with the same size is skipped.
     */
    private val folders: () -> Map<String, List<File>> = { emptyMap() },
    /** On the main thread after each copy: true when it worked, with a short description. */
    private val onCopied: (ok: Boolean, text: String) -> Unit = { _, _ -> },
) {
    data class ApkOffer(val name: String, val uri: Uri, val sha256: String, val bytes: Long)

    private val appContext = context.applicationContext
    private val resolver: ContentResolver = appContext.contentResolver
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "usb-stick").apply { isDaemon = true } }

    /** The granted stick root, or null before the user allowed access. */
    var treeUri by mutableStateOf(prefs.getString(KEY_TREE, null)?.let(Uri::parse))
        private set

    /** The granted stick is plugged in and readable. */
    var present by mutableStateOf(false)
        private set

    /** What the last copy did, for the settings row. */
    var status by mutableStateOf<String?>(prefs.getString(KEY_STATUS, null))
        private set

    var busy by mutableStateOf(false)
        private set

    /** A build on the stick that differs from this one; the UI asks whether to install it. */
    var offer by mutableStateOf<ApkOffer?>(null)
        private set

    /**
     * The intent that asks for access to the stick: the short "allow access to the USB drive"
     * dialog where the system has it (Android 7–9), otherwise the folder picker.
     */
    fun accessIntent(): Intent {
        val storage = appContext.getSystemService(StorageManager::class.java)
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.N..Build.VERSION_CODES.P) {
            val volume = storage?.storageVolumes?.firstOrNull { it.isRemovable && it.state == "mounted" }
            @Suppress("DEPRECATION")
            volume?.createAccessIntent(null)?.let { return it }
        }
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        )
    }

    fun onAccessResult(uri: Uri?) {
        if (uri == null) {
            log("usb stick: access not granted")
            return
        }
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }.onFailure { log("usb stick: cannot keep the grant: $it") }
        prefs.edit().putString(KEY_TREE, uri.toString()).apply()
        treeUri = uri
        log("usb stick: access granted to $uri")
        check(force = true)
    }

    /**
     * Looks for the stick. [force] copies even when a copy ran recently: a mount broadcast or the
     * user's tap. App start only copies when the last copy is old, so a stick left in the car
     * doesn't fill up with a log per drive.
     */
    fun check(force: Boolean) {
        val tree = treeUri ?: return
        worker.execute {
            val readable = rootDocument(tree) != null
            main.post { present = readable }
            if (!readable) return@execute
            val last = prefs.getLong(KEY_LAST_SYNC, 0L)
            if (force || System.currentTimeMillis() - last > AUTO_SYNC_MILLIS) sync(tree)
            findOffer(tree)
        }
    }

    fun forget() {
        treeUri?.let { uri ->
            runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        }
        prefs.edit().remove(KEY_TREE).apply()
        treeUri = null
        present = false
        offer = null
    }

    /** The system installer for [apk]; the install replaces this app, which then restarts. */
    fun installIntent(apk: ApkOffer): Intent {
        log("usb stick: installing ${apk.name} sha256=${apk.sha256.take(12)}")
        @Suppress("DEPRECATION")
        return Intent(Intent.ACTION_INSTALL_PACKAGE)
            .setDataAndType(apk.uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, false)
            .putExtra(Intent.EXTRA_RETURN_RESULT, false)
    }

    /** Don't offer this exact file again; a new build on the stick is offered as usual. */
    fun dismissOffer(apk: ApkOffer) {
        prefs.edit().putString(KEY_DISMISSED, apk.sha256).apply()
        offer = null
    }

    fun close() {
        worker.shutdownNow()
    }

    private fun sync(tree: Uri) {
        main.post { busy = true }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val result = runCatching {
            val root = rootDocument(tree) ?: error("stick not readable")
            val folder = childDirectory(tree, root, FOLDER)
            val logDoc = createFile(folder, "text/plain", "xcertplay-$stamp.txt")
            open(logDoc).use { writeLog(it) }
            val reportCopied = copyReport(tree, folder)
            val backedUp = copyBackup(tree, folder)
            val copied = copyFolder(tree, folder, "obd", recordings())
            val extra = folders().entries.mapNotNull { (name, files) ->
                if (files.isEmpty()) return@mapNotNull null
                val count = runCatching { copyFolder(tree, folder, name, files) }
                    .onFailure { log("usb stick: copying $name failed: $it") }
                    .getOrDefault(0)
                "$count $name"
            }
            pruneLogs(tree, folder)
            "xcertplay-$stamp.txt" + (if (reportCopied) " + carro.txt" else "") + " + $copied OBD" +
                (if (backedUp > 0) " + backup" else "") + extra.joinToString("") { " + $it" }
        }
        val text = result.fold(
            onSuccess = { "ok $stamp: $it" },
            onFailure = { "falhou $stamp: ${it.message ?: it.javaClass.simpleName}" },
        )
        log("usb stick: copy $text")
        val edit = prefs.edit().putString(KEY_STATUS, text)
        if (result.isSuccess) edit.putLong(KEY_LAST_SYNC, System.currentTimeMillis())
        edit.apply()
        main.post {
            status = text
            busy = false
            onCopied(result.isSuccess, text)
        }
    }

    /** Copies [files] into the stick folder [name], skipping copies of the same size; returns how many it wrote. */
    private fun copyFolder(tree: Uri, folder: Uri, name: String, files: List<File>): Int {
        val target = childDirectory(tree, folder, name)
        val existing = children(tree, target).associateBy { it.name }
        var copied = 0
        for (file in files) {
            if (!file.isFile) continue
            val old = existing[file.name]
            if (old != null && old.size == file.length()) continue
            // A file still being written grows; replace the older copy.
            old?.let { delete(it.uri) }
            val doc = createFile(target, "text/csv", file.name)
            open(doc).use { out -> FileInputStream(file).use { it.copyTo(out) } }
            copied++
        }
        return copied
    }

    /**
     * Copies the car data (trips, refuels, maintenance) to `backup/` on the stick, replacing the
     * previous copy, so the history survives a reinstall or a head unit reset.
     */
    private fun copyBackup(tree: Uri, folder: Uri): Int {
        val files = backup().filter { it.isFile }
        if (files.isEmpty()) return 0
        val backupFolder = childDirectory(tree, folder, BACKUP_FOLDER)
        val existing = children(tree, backupFolder).associateBy { it.name }
        for (file in files) {
            existing[file.name]?.let { delete(it.uri) }
            val doc = createFile(backupFolder, "text/plain", file.name)
            open(doc).use { out -> file.inputStream().use { it.copyTo(out) } }
        }
        return files.size
    }

    /** Overwrites `carro.txt` with the newest one, so the stick always has a single report. */
    private fun copyReport(tree: Uri, folder: Uri): Boolean {
        val source = report()?.takeIf { it.isFile } ?: return false
        children(tree, folder).firstOrNull { it.name == NAME }?.let { delete(it.uri) }
        val doc = createFile(folder, "text/plain", NAME)
        open(doc).use { out -> source.inputStream().use { it.copyTo(out) } }
        return true
    }

    private fun findOffer(tree: Uri) {
        val found = runCatching {
            val root = rootDocument(tree) ?: return@runCatching null
            val apk = children(tree, root)
                .filter { it.name.startsWith(APK_PREFIX, ignoreCase = true) && it.name.endsWith(".apk", ignoreCase = true) }
                .maxByOrNull { it.modified }
                ?: return@runCatching null
            val sha = resolver.openInputStream(apk.uri)?.use(::sha256) ?: return@runCatching null
            val installed = installedSha256()
            when {
                sha == installed -> null
                sha == prefs.getString(KEY_DISMISSED, null) -> null
                else -> ApkOffer(apk.name, apk.uri, sha, apk.size)
            }
        }.onFailure { log("usb stick: looking for an update failed: $it") }.getOrNull()
        if (found != null) log("usb stick: ${found.name} differs from the running build")
        main.post { offer = found }
    }

    /** SHA-256 of the running APK, cached per install so it is hashed once. */
    private fun installedSha256(): String? {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        val key = "${info.lastUpdateTime}"
        if (prefs.getString(KEY_INSTALLED_AT, null) == key) prefs.getString(KEY_INSTALLED_SHA, null)?.let { return it }
        val sha = FileInputStream(appContext.applicationInfo.sourceDir).use(::sha256)
        prefs.edit().putString(KEY_INSTALLED_AT, key).putString(KEY_INSTALLED_SHA, sha).apply()
        return sha
    }

    private fun pruneLogs(tree: Uri, folder: Uri) {
        children(tree, folder)
            .filter { it.name.startsWith("xcertplay-") && it.name.endsWith(".txt") }
            .sortedByDescending { it.name }
            .drop(KEEP_LOGS)
            .forEach { delete(it.uri) }
    }

    // --- Storage Access Framework plumbing -------------------------------------------------

    private data class Child(val name: String, val uri: Uri, val directory: Boolean, val size: Long, val modified: Long)

    private fun rootDocument(tree: Uri): Uri? = runCatching {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        resolver.query(root, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) root else null
        }
    }.getOrNull()

    private fun children(tree: Uri, parent: Uri): List<Child> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        return resolver.query(children, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        Child(
                            name = cursor.getString(1) ?: continue,
                            uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)),
                            directory = cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                            size = if (cursor.isNull(3)) 0L else cursor.getLong(3),
                            modified = if (cursor.isNull(4)) 0L else cursor.getLong(4),
                        ),
                    )
                }
            }
        }.orEmpty()
    }

    private fun childDirectory(tree: Uri, parent: Uri, name: String): Uri =
        children(tree, parent).firstOrNull { it.directory && it.name == name }?.uri
            ?: DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: error("cannot create $name")

    private fun createFile(parent: Uri, mime: String, name: String): Uri =
        DocumentsContract.createDocument(resolver, parent, mime, name) ?: error("cannot create $name")

    /**
     * The stick may be pulled out right after the "saved" message, so closing a file waits until
     * its bytes are on the stick, not just in the page cache.
     */
    private fun open(document: Uri): OutputStream {
        val descriptor = resolver.openFileDescriptor(document, "w") ?: error("cannot write $document")
        val stream = java.io.FileOutputStream(descriptor.fileDescriptor)
        return object : java.io.FilterOutputStream(java.io.BufferedOutputStream(stream, 64 * 1024)) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                try {
                    out.flush()
                    runCatching { descriptor.fileDescriptor.sync() }
                } finally {
                    runCatching { stream.close() }
                    descriptor.close()
                }
            }
        }
    }

    private fun delete(document: Uri) {
        runCatching { DocumentsContract.deleteDocument(resolver, document) }
    }

    private fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val PREFS = "usb_stick"
        const val NAME = "carro.txt"
        const val BACKUP_FOLDER = "backup"
        const val KEY_TREE = "tree"
        const val KEY_STATUS = "status"
        const val KEY_LAST_SYNC = "last_sync"
        const val KEY_DISMISSED = "dismissed_sha"
        const val KEY_INSTALLED_AT = "installed_at"
        const val KEY_INSTALLED_SHA = "installed_sha"
        const val FOLDER = "xcertplay-logs"
        const val APK_PREFIX = "carplay-NOVO"
        const val APK_MIME = "application/vnd.android.package-archive"
        const val KEEP_LOGS = 30
        const val AUTO_SYNC_MILLIS = 6 * 60 * 60 * 1000L
    }
}
