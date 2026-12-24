package dev.echo.data.local

private data class Recording(val duration: Long, val bytes: Long, val codec: String)

// A stamp starts with "modified-size". Moving a file can change its date but never its size.
private fun Track.recording(): Recording? {
    val bytes = stamp.substringBefore(':').substringAfter('-', "").toLongOrNull() ?: 0L
    if (remote || cueStart != null || duration <= 0 || bytes <= 0) return null
    return Recording(duration, bytes, codec)
}

private val Track.file
    get() = path.substringAfterLast('/')

/**
 * Finds files that were moved or renamed: the new id of a track mapped to its old one. Length and
 * file size must be equal, and so must the title or the file name. Each side needs a single
 * candidate, so copies of one song never trade their history.
 */
fun movedFiles(added: List<Track>, gone: List<Track>): Map<String, String> {
    val before = gone.groupBy { it.recording() }
    return added
        .groupBy { it.recording() }
        .mapNotNull { (key, matches) ->
            val now = matches.singleOrNull()
            val old = if (key == null) null else before[key]?.singleOrNull()
            if (now == null || old == null) null
            else if (now.title != old.title && now.file != old.file) null else now.id to old.id
        }
        .toMap()
}
