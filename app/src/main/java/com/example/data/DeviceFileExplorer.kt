package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

enum class FileSearchFilter(val labelAr: String, val extensions: Set<String>) {
    ALL("الكل (*)", emptySet()),
    AUDIO("صوتيات (WAV/MP3)", setOf("wav", "mp3", "ogg", "flac", "m4a", "aac")),
    SF2("SoundFont (SF2)", setOf("sf2")),
    HTML("صفحات HTML", setOf("html", "htm")),
    APK("حزم APK", setOf("apk"))
}

data class GrantedFolderInfo(
    val uri: Uri,
    val displayName: String,
    val isPersisted: Boolean
)

data class DeviceFileEntry(
    val id: String,
    val name: String,
    val relativePath: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val mimeType: String,
    val uri: Uri,
    val sourceLabel: String
) {
    val extension: String
        get() = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
}

data class DeviceSearchResult(
    val entries: List<DeviceFileEntry>,
    val scannedEntriesCount: Int,
    val truncated: Boolean
)

object DeviceFileExplorer {

    private const val MAX_DEPTH = 12
    private const val MAX_SCANNED_ITEMS = 6000

    fun matchesSearchFilter(
        fileName: String,
        relativePath: String,
        query: String,
        filter: FileSearchFilter
    ): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (filter.extensions.isNotEmpty() && ext !in filter.extensions) {
            return false
        }
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return true
        val tokens = trimmed.lowercase(Locale.ROOT).split(' ').filter { it.isNotBlank() }
        val haystackName = fileName.lowercase(Locale.ROOT)
        val haystackPath = relativePath.lowercase(Locale.ROOT)
        return tokens.all { token ->
            haystackName.contains(token) || haystackPath.contains(token)
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024f
        if (kb < 1024f) return "${"%.1f".format(Locale.US, kb)} KB"
        val mb = kb / 1024f
        return "${"%.2f".format(Locale.US, mb)} MB"
    }

    fun takeFolderPermission(context: Context, treeUri: Uri): Boolean {
        return try {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun releaseFolderPermission(context: Context, treeUri: Uri) {
        try {
            context.contentResolver.releasePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Throwable) {
        }
    }

    fun getGrantedFolders(
        context: Context,
        sessionUris: Set<Uri>
    ): List<GrantedFolderInfo> {
        val persisted = try {
            context.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
                .map { it.uri }
                .toSet()
        } catch (_: Throwable) {
            emptySet()
        }
        val all = (persisted + sessionUris).distinctBy { it.toString() }
        return all.map { uri ->
            GrantedFolderInfo(
                uri = uri,
                displayName = resolveTreeDisplayName(context, uri),
                isPersisted = uri in persisted
            )
        }
    }

    private fun resolveTreeDisplayName(context: Context, treeUri: Uri): String {
        try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
            return docId.substringAfter(':', docId).ifBlank { "مجلد مختار" }
        } catch (_: Throwable) {
            return treeUri.lastPathSegment ?: "مجلد مختار"
        }
    }

    fun searchAllSources(
        context: Context,
        sessionTreeUris: Set<Uri>,
        query: String,
        filter: FileSearchFilter,
        maxResults: Int = 250
    ): DeviceSearchResult {
        val results = ArrayList<DeviceFileEntry>(64)
        val seenUris = HashSet<String>()
        var scannedCount = 0
        var truncated = false

        fun tryAdd(entry: DeviceFileEntry) {
            if (!matchesSearchFilter(entry.name, entry.relativePath, query, filter)) return
            if (!seenUris.add(entry.uri.toString())) return
            if (results.size < maxResults) {
                results.add(entry)
            } else {
                truncated = true
            }
        }

        // 0. Ensure bundled WebAudio AudioWorklet HTML is directly accessible and up to date in filesDir
        try {
            val bundledTarget = File(context.filesDir, "aura_multi_worklet_v4.html")
            val assetBytes = context.assets.open("web/aura_multi_worklet.html").use { it.readBytes() }
            if (!bundledTarget.exists() || bundledTarget.length() != assetBytes.size.toLong()) {
                bundledTarget.writeBytes(assetBytes)
            }
        } catch (_: Throwable) {
        }

        // 1. App local storage (cacheDir & filesDir) via FileProvider
        val appRoots = listOf(
            "ذاكرة التطبيق المؤقتة" to context.cacheDir,
            "ملفات التطبيق المدمجة" to context.filesDir
        )
        for ((sourceLabel, rootDir) in appRoots) {
            if (rootDir == null || !rootDir.exists()) continue
            scanLocalDirectory(rootDir, rootDir.name, sourceLabel, maxDepth = 4) { file, relPath ->
                scannedCount++
                val uri = try {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                } catch (_: Throwable) {
                    Uri.fromFile(file)
                }
                val mime = inferMimeType(file.name)
                tryAdd(
                    DeviceFileEntry(
                        id = "local:${file.absolutePath}",
                        name = file.name,
                        relativePath = relPath,
                        sizeBytes = file.length(),
                        lastModifiedMs = file.lastModified(),
                        mimeType = mime,
                        uri = uri,
                        sourceLabel = sourceLabel
                    )
                )
            }
        }

        // 2. MediaStore.Downloads (API 29+ zero-permission access to Downloads created by app)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            scanMediaStoreDownloads(context) { entry ->
                scannedCount++
                tryAdd(entry)
            }
        }

        // 3. Recursive SAF Tree scan across every user-selected folder on the device
        val folders = getGrantedFolders(context, sessionTreeUris)
        for (folder in folders) {
            if (scannedCount >= MAX_SCANNED_ITEMS || results.size >= maxResults) {
                truncated = true
                break
            }
            val countAfter = scanSafTreeRecursive(
                context = context,
                treeUri = folder.uri,
                rootName = folder.displayName,
                currentScanned = scannedCount
            ) { entry ->
                tryAdd(entry)
            }
            scannedCount = countAfter
            if (scannedCount >= MAX_SCANNED_ITEMS) {
                truncated = true
            }
        }

        val sorted = results.sortedByDescending { it.lastModifiedMs }
        return DeviceSearchResult(
            entries = sorted,
            scannedEntriesCount = scannedCount,
            truncated = truncated
        )
    }

    internal fun scanLocalDirectory(
        dir: File,
        prefix: String,
        sourceLabel: String,
        maxDepth: Int,
        onFile: (File, String) -> Unit
    ) {
        val queue = ArrayDeque<Triple<File, String, Int>>()
        queue.add(Triple(dir, prefix, 0))
        while (queue.isNotEmpty()) {
            val (curDir, relPath, depth) = queue.removeFirst()
            val children = curDir.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    val dn = child.name.lowercase(Locale.ROOT)
                    if (dn in setOf("datastore", "app_webview", "webview", "org.chromium", "code_cache", "profileinstaller")) {
                        continue
                    }
                    if (depth < maxDepth) {
                        queue.add(Triple(child, "$relPath/${child.name}", depth + 1))
                    }
                } else if (child.isFile) {
                    onFile(child, relPath)
                }
            }
        }
    }

    private fun scanMediaStoreDownloads(
        context: Context,
        onEntry: (DeviceFileEntry) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.RELATIVE_PATH,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.DATE_MODIFIED,
            MediaStore.Downloads.MIME_TYPE
        )
        try {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Downloads.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idCol = c.getColumnIndex(MediaStore.Downloads._ID)
                val nameCol = c.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
                val pathCol = c.getColumnIndex(MediaStore.Downloads.RELATIVE_PATH)
                val sizeCol = c.getColumnIndex(MediaStore.Downloads.SIZE)
                val modCol = c.getColumnIndex(MediaStore.Downloads.DATE_MODIFIED)
                val mimeCol = c.getColumnIndex(MediaStore.Downloads.MIME_TYPE)
                while (c.moveToNext()) {
                    if (idCol < 0 || nameCol < 0) continue
                    val id = c.getLong(idCol)
                    val name = c.getString(nameCol) ?: continue
                    val relPath = (if (pathCol >= 0) c.getString(pathCol) else null)
                        ?.trimEnd('/')
                        ?.ifBlank { "Downloads" }
                        ?: "Downloads"
                    val size = if (sizeCol >= 0) c.getLong(sizeCol) else 0L
                    val modSec = if (modCol >= 0) c.getLong(modCol) else 0L
                    val mime = (if (mimeCol >= 0) c.getString(mimeCol) else null) ?: inferMimeType(name)
                    val uri = Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id.toString())
                    onEntry(
                        DeviceFileEntry(
                            id = "ms:$id",
                            name = name,
                            relativePath = relPath,
                            sizeBytes = size,
                            lastModifiedMs = modSec * 1000L,
                            mimeType = mime,
                            uri = uri,
                            sourceLabel = "التنزيلات"
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun scanSafTreeRecursive(
        context: Context,
        treeUri: Uri,
        rootName: String,
        currentScanned: Int,
        onEntry: (DeviceFileEntry) -> Unit
    ): Int {
        var scanned = currentScanned
        val rootDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Throwable) {
            return scanned
        }

        data class DirNode(val docId: String, val path: String, val depth: Int)

        val queue = ArrayDeque<DirNode>()
        val visited = HashSet<String>()
        queue.add(DirNode(rootDocId, rootName, 0))
        visited.add(rootDocId)

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        while (queue.isNotEmpty() && scanned < MAX_SCANNED_ITEMS) {
            val node = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, node.docId)
            try {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                    val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                    while (c.moveToNext() && scanned < MAX_SCANNED_ITEMS) {
                        val childId = if (idCol >= 0) c.getString(idCol) else null
                        if (childId.isNullOrBlank()) continue
                        val name = if (nameCol >= 0) c.getString(nameCol) ?: "" else ""
                        if (name.isBlank()) continue
                        val mime = if (mimeCol >= 0) c.getString(mimeCol) ?: "" else ""
                        scanned++

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (node.depth < MAX_DEPTH && visited.add(childId)) {
                                queue.add(DirNode(childId, "${node.path}/$name", node.depth + 1))
                            }
                        } else {
                            val size = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else 0L
                            val mod = if (modCol >= 0 && !c.isNull(modCol)) c.getLong(modCol) else 0L
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            onEntry(
                                DeviceFileEntry(
                                    id = "saf:$childId",
                                    name = name,
                                    relativePath = node.path,
                                    sizeBytes = size,
                                    lastModifiedMs = mod,
                                    mimeType = mime.ifBlank { inferMimeType(name) },
                                    uri = docUri,
                                    sourceLabel = rootName
                                )
                            )
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return scanned
    }

    fun inferMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
            "m4a", "aac" -> "audio/mp4"
            "sf2" -> "application/octet-stream"
            "html", "htm" -> "text/html"
            "apk" -> "application/vnd.android.package-archive"
            "pdf" -> "application/pdf"
            "txt", "log" -> "text/plain"
            else -> "*/*"
        }
    }
}
