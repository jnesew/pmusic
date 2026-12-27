package org.pmusic.local

internal fun displayName(value: String): String =
    value.take(512).filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        .trim().ifEmpty { "Unknown title" }

private val audioExtensions = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")
internal fun isAudio(mime: String, name: String): Boolean =
    mime.startsWith("audio/") || (mime == "application/octet-stream" || mime.isEmpty()) &&
        name.substringAfterLast('.', "").lowercase() in audioExtensions
