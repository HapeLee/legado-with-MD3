package io.legado.app.help.book

import io.legado.app.constant.AppLog
import io.legado.app.domain.model.ChapterSourceOverride
import io.legado.app.utils.MD5Utils
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal class ChapterSourceEditedException : IOException("本章有手工修改，已取消换源")

@Serializable
internal data class DefaultChapterText(
    val content: String,
    val digest: String,
    val themeFingerprint: String?,
    val edited: Boolean,
) {
    fun isValid(): Boolean = content.isNotBlank() && content.length <= ChapterSourceCache.MAX_DEFAULT_CHARS &&
        digest == MD5Utils.md5Encode(content)
}

@Serializable
internal data class ChapterSourceMetadata(
    val bookUrl: String,
    val chapterUrl: String,
    val defaultOrigin: String,
    val defaultChapterTitle: String,
    val origin: String,
    val originName: String,
    val contentDigest: String,
    // Older records have no snapshot and restore through the default source.
    val defaultText: DefaultChapterText? = null,
    val themeFingerprint: String? = null,
) {
    fun visibleSource(bookUrl: String, chapterUrl: String, defaultOrigin: String, local: Boolean): ChapterSourceOverride? =
        if (local || defaultOrigin.isBlank() || origin.isBlank() || origin == defaultOrigin ||
            this.bookUrl != bookUrl || this.chapterUrl != chapterUrl || this.defaultOrigin != defaultOrigin
        ) null else ChapterSourceOverride(origin, originName.ifBlank { origin })

    fun hasManualChanges(content: String): Boolean = contentDigest != MD5Utils.md5Encode(content)
}

/** The caller holds the chapter cache lock for content and sidecar operations. */
internal object ChapterSourceCache {
    const val SUFFIX = ".source-v1"
    const val MAX_DEFAULT_CHARS = 50_000

    fun file(contentFile: File): File = File(contentFile.path + SUFFIX)

    fun read(contentFile: File): ChapterSourceMetadata? {
        val sidecar = file(contentFile)
        if (!contentFile.isFile || !sidecar.isFile) return null
        return try {
            Json.decodeFromString<ChapterSourceMetadata>(sidecar.readText())
        } catch (error: SerializationException) {
            AppLog.put("无法解析章节来源: ${sidecar.name}", error)
            null
        } catch (error: IOException) {
            AppLog.put("无法读取章节来源: ${sidecar.name}", error)
            null
        }
    }

    fun write(contentFile: File, metadata: ChapterSourceMetadata) {
        val target = file(contentFile).toPath()
        val pending = Files.createTempFile(target.parent, ".source-", ".tmp")
        try {
            pending.toFile().writeText(Json.encodeToString(metadata))
            Files.move(pending, target, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    fun clear(contentFile: File) {
        val sidecar = file(contentFile)
        try {
            Files.deleteIfExists(sidecar.toPath())
        } catch (error: IOException) {
            AppLog.put("无法清理章节来源: ${sidecar.name}", error)
        }
    }
}

internal data class ChapterSourceSnapshot(
    val metadata: ChapterSourceMetadata,
    val content: String,
) {
    val hasManualChanges: Boolean get() = metadata.hasManualChanges(content)
}
