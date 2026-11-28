package br.com.lembrahora.share

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

internal data class CachedAudio(
    val file: File,
    val sha256: String,
    val fileName: String,
    val sizeBytes: Long
)

internal object AudioStorage {
    const val MAX_AUDIO_BYTES = 25L * 1024L * 1024L
    private val shaRegex = Regex("^[a-f0-9]{64}$")
    private val unsafeChars = Regex("[^A-Za-z0-9._-]")

    fun customSoundsDir(context: Context): File =
        File(context.filesDir, "custom_sounds").apply { mkdirs() }

    fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.replace(unsafeChars, "_").trim('.')
        return cleaned.take(80).ifBlank { "audio.bin" }
    }

    fun isValidSha256(value: String): Boolean = shaRegex.matches(value)

    fun knownAudioSha256(context: Context): List<String> {
        val dir = customSoundsDir(context)
        return dir.listFiles()?.mapNotNull { sub ->
            if (sub.isDirectory && isValidSha256(sub.name) &&
                sub.listFiles()?.any { it.isFile && it.length() in 1..MAX_AUDIO_BYTES } == true
            ) sub.name else null
        }.orEmpty()
    }

    fun findCachedFile(context: Context, sha256: String): CachedAudio? {
        if (!isValidSha256(sha256)) return null
        val folder = File(customSoundsDir(context), sha256)
        val file = folder.listFiles()?.firstOrNull { it.isFile && it.length() in 1..MAX_AUDIO_BYTES }
            ?: return null
        return CachedAudio(file, sha256, file.name, file.length())
    }

    fun ensureLocalAudio(
        context: Context,
        soundUri: String,
        existingSha256: String = "",
        existingName: String = ""
    ): CachedAudio? {
        if (soundUri.isBlank()) return null
        if (existingSha256.isNotBlank()) {
            findCachedFile(context, existingSha256)?.let { return it }
        }
        val parsed = runCatching { Uri.parse(soundUri) }.getOrNull() ?: return null
        if (parsed.scheme == "file") {
            val file = parsed.path?.let(::File)?.takeIf { it.isFile && it.length() in 1..MAX_AUDIO_BYTES }
                ?: return null
            val sha = file.inputStream().use { computeSha256AndCheckSize(it) } ?: return null
            return findCachedFile(context, sha) ?: storeStream(
                context,
                file.inputStream(),
                existingName.ifBlank { file.name },
                expectedSha256 = sha
            )
        }
        val displayName = existingName.ifBlank {
            runCatching {
                context.contentResolver.query(parsed, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            }.getOrNull().orEmpty()
        }.ifBlank { "audio_${System.currentTimeMillis()}" }

        return runCatching {
            context.contentResolver.openInputStream(parsed)?.use { input ->
                storeStream(context, input, displayName)
            }
        }.getOrNull()
    }

    fun storeVerifiedIncoming(
        context: Context,
        sourceFile: File,
        expectedSha256: String,
        expectedSize: Long,
        fileName: String
    ): CachedAudio? {
        if (!isValidSha256(expectedSha256)) return null
        if (expectedSize !in 1..MAX_AUDIO_BYTES) return null
        findCachedFile(context, expectedSha256)?.let { return it }
        if (!sourceFile.isFile || sourceFile.length() != expectedSize) return null
        return runCatching {
            sourceFile.inputStream().use { input ->
                storeStream(context, input, fileName, expectedSha256 = expectedSha256, expectedSize = expectedSize)
            }
        }.getOrNull()
    }

    fun storeVerifiedIncomingStream(
        context: Context,
        inputStream: InputStream,
        expectedSha256: String,
        expectedSize: Long,
        fileName: String
    ): CachedAudio? {
        if (!isValidSha256(expectedSha256)) return null
        if (expectedSize !in 1..MAX_AUDIO_BYTES) return null
        findCachedFile(context, expectedSha256)?.let { return it }
        return runCatching {
            storeStream(context, inputStream, fileName, expectedSha256 = expectedSha256, expectedSize = expectedSize)
        }.getOrNull()
    }

    private fun storeStream(
        context: Context,
        input: InputStream,
        rawName: String,
        expectedSha256: String? = null,
        expectedSize: Long? = null
    ): CachedAudio? {
        val safeName = sanitizeFileName(rawName)
        val root = customSoundsDir(context)
        val temp = File.createTempFile("incoming_", ".tmp", root)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val buffer = ByteArray(16 * 1024)
            temp.outputStream().use { out ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_AUDIO_BYTES) return null
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                }
            }
            if (total <= 0L) return null
            if (expectedSize != null && total != expectedSize) return null
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (expectedSha256 != null && sha != expectedSha256) return null

            val targetDir = File(root, sha).apply { mkdirs() }
            val existing = targetDir.listFiles()?.firstOrNull { it.isFile && it.length() == total }
            if (existing != null) {
                return CachedAudio(existing, sha, existing.name, total)
            }
            val dest = File(targetDir, safeName)
            if (!temp.renameTo(dest)) {
                temp.copyTo(dest, overwrite = true)
                temp.delete()
            }
            return CachedAudio(dest, sha, dest.name, total)
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun computeSha256AndCheckSize(input: InputStream): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > MAX_AUDIO_BYTES) return null
            digest.update(buffer, 0, read)
        }
        if (total <= 0L) return null
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
