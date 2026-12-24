package com.explorer.fileexplorer.core.model

/** Where a tapped file opens. */
enum class ViewerTarget { DOCUMENT, GALLERY, EDITOR, EXTERNAL }

/** The file types the app can show itself, so a tap doesn't hand them to another app. */
object BuiltInViewers {
    val DOCUMENT_EXTENSIONS = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "epub")
    val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")

    /** ".ts" stays with the editor as TypeScript, which is far more common in a file manager than MPEG-TS. */
    val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mkv", "webm", "mov", "3gp", "3g2", "avi", "mpeg", "mpg", "flv")

    private val CODE_EXTENSIONS = setOf(
        "kt", "java", "py", "js", "ts", "json", "xml", "html", "css", "sh", "ps1", "md", "txt", "yml", "yaml",
        "toml", "cfg", "ini", "conf", "log", "csv", "sql", "c", "cpp", "h", "rs", "go", "rb", "php", "swift",
        "gradle", "properties",
    )

    fun targetFor(item: FileItem): ViewerTarget {
        if (item.isDirectory || !item.path.startsWith("/")) return ViewerTarget.EXTERNAL
        val extension = item.extension.lowercase()
        return when {
            extension in DOCUMENT_EXTENSIONS -> ViewerTarget.DOCUMENT
            extension in IMAGE_EXTENSIONS || extension in VIDEO_EXTENSIONS -> ViewerTarget.GALLERY
            item.isText || extension in CODE_EXTENSIONS -> ViewerTarget.EDITOR
            else -> ViewerTarget.EXTERNAL
        }
    }
}
