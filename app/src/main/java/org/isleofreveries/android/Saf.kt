package org.isleofreveries.android

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns

/**
 * Small helpers around the Storage Access Framework. We intentionally use the framework
 * DocumentsContract API directly instead of pulling in AndroidX DocumentFile.
 */
object Saf {

    data class Doc(val uri: Uri, val name: String, val mime: String, val size: Long) {
        val isDir: Boolean get() = mime == DocumentsContract.Document.MIME_TYPE_DIR
    }

    fun displayName(resolver: ContentResolver, uri: Uri): String {
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx) ?: ""
                }
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment ?: ""
    }

    fun listChildren(resolver: ContentResolver, treeUri: Uri, parentDocId: String): List<Doc> {
        val result = ArrayList<Doc>()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        try {
            resolver.query(childrenUri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    val size = if (c.isNull(3)) -1L else c.getLong(3)
                    result.add(Doc(DocumentsContract.buildDocumentUriUsingTree(treeUri, id), name, mime, size))
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    /** Breadth-first search for files below a picked tree, up to [maxDepth] folders deep. */
    fun findInTree(resolver: ContentResolver, treeUri: Uri, maxDepth: Int, accept: (name: String) -> Boolean): List<Pair<String, Doc>> {
        val found = ArrayList<Pair<String, Doc>>()
        val queue = ArrayDeque<Pair<String, String>>() // (docId, path)
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        queue.add(rootId to "")
        var depth = 0
        while (queue.isNotEmpty() && depth <= maxDepth) {
            var levelCount = queue.size
            while (levelCount-- > 0) {
                val (docId, path) = queue.removeFirstOrNull() ?: break
                for (doc in listChildren(resolver, treeUri, docId)) {
                    val childPath = if (path.isEmpty()) doc.name else "$path/${doc.name}"
                    if (doc.isDir) {
                        if (depth < maxDepth) queue.add(doc.uri.let { DocumentsContract.getDocumentId(it) } to childPath)
                    } else if (accept(doc.name)) {
                        found.add(childPath to doc)
                    }
                }
            }
            depth++
        }
        return found
    }

    /** The document URI of the picked tree root (used for createDocument). */
    fun treeRootDocumentUri(treeUri: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))

    /** Creates a document in the picked tree, or returns null. Existing files are not overwritten. */
    fun createDocument(resolver: ContentResolver, treeUri: Uri, mime: String, name: String): Uri? =
        try {
            DocumentsContract.createDocument(resolver, treeRootDocumentUri(treeUri), mime, name)
        } catch (_: Exception) {
            null
        }

    /** Opens a stream to overwrite a document if it exists, else creates it. */
    fun openOrCreateForWrite(resolver: ContentResolver, treeUri: Uri, mime: String, name: String): java.io.OutputStream? {
        val existing = listChildren(resolver, treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            .firstOrNull { !it.isDir && it.name.equals(name, ignoreCase = true) }
        val uri = existing?.uri ?: createDocument(resolver, treeUri, mime, name) ?: return null
        return try {
            resolver.openOutputStream(uri, "wt")
        } catch (_: Exception) {
            try {
                resolver.openOutputStream(uri, "w")
            } catch (_: Exception) {
                null
            }
        }
    }
}
