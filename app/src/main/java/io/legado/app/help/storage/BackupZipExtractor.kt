package io.legado.app.help.storage

import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * 备份 ZIP 解压安全边界。
 *
 * 备份文件属于不可信输入：解压前和解压中同时限制路径、重复条目、条目数和展开大小，
 * 防止 Zip Slip、覆盖同名文件和压缩炸弹。
 */
internal object BackupZipExtractor {

    data class Limits(
        val maxEntryCount: Int = 10_000,
        val maxEntryBytes: Long = 512L * 1024 * 1024,
        val maxTotalBytes: Long = 2L * 1024 * 1024 * 1024,
    )

    fun extract(
        input: InputStream,
        targetDir: File,
        limits: Limits = Limits(),
        filter: ((String) -> Boolean)? = null,
        checkCancelled: () -> Unit = {},
    ): List<File> {
        targetDir.mkdirs()
        val targetRoot = targetDir.canonicalFile
        val normalizedNames = hashSetOf<String>()
        val files = mutableListOf<File>()
        var entryCount = 0
        var totalBytes = 0L

        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                checkCancelled()
                val entry = zip.nextEntry ?: break
                entryCount++
                if (entryCount > limits.maxEntryCount) {
                    error("备份 ZIP 条目数量超过限制")
                }
                val normalizedName = normalizeEntryName(entry.name)
                val duplicateKey = normalizedName.lowercase(Locale.ROOT)
                if (!normalizedNames.add(duplicateKey)) {
                    error("备份 ZIP 存在重复条目：$normalizedName")
                }

                val target = File(targetRoot, normalizedName).canonicalFile
                if (target != targetRoot &&
                    !target.path.startsWith(targetRoot.path + File.separator)
                ) {
                    error("备份 ZIP 条目越界：$normalizedName")
                }

                if (entry.isDirectory) {
                    target.mkdirs()
                    continue
                }
                if (filter != null && !filter(normalizedName)) continue
                target.parentFile?.mkdirs()

                var entryBytes = 0L
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                target.outputStream().use { output ->
                    while (true) {
                        checkCancelled()
                        val read = zip.read(buffer)
                        if (read < 0) break
                        entryBytes += read
                        totalBytes += read
                        if (entryBytes > limits.maxEntryBytes) {
                            error("备份 ZIP 单个条目超过大小限制：$normalizedName")
                        }
                        if (totalBytes > limits.maxTotalBytes) {
                            error("备份 ZIP 解压总大小超过限制")
                        }
                        output.write(buffer, 0, read)
                    }
                }
                files += target
            }
        }
        check(entryCount > 0) { "备份文件不是有效的 ZIP 压缩包或为空" }
        return files
    }

    /** 校验 ZIP 压缩包路径、重名与大小上限但不落盘写文件；用于清空恢复前置门禁。 */
    fun validate(
        input: InputStream,
        limits: Limits = Limits(),
        checkCancelled: () -> Unit = {},
    ): Boolean = try {
        val normalizedNames = hashSetOf<String>()
        var entryCount = 0
        var totalBytes = 0L
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)

        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                checkCancelled()
                val entry = zip.nextEntry ?: break
                entryCount++
                check(entryCount <= limits.maxEntryCount) { "备份 ZIP 条目数量超过限制" }
                val normalizedName = normalizeEntryName(entry.name)
                val duplicateKey = normalizedName.lowercase(Locale.ROOT)
                check(normalizedNames.add(duplicateKey)) { "备份 ZIP 存在重复条目：$normalizedName" }
                if (entry.isDirectory) continue

                var entryBytes = 0L
                while (true) {
                    checkCancelled()
                    val read = zip.read(buffer)
                    if (read < 0) break
                    entryBytes += read
                    totalBytes += read
                    check(entryBytes <= limits.maxEntryBytes) {
                        "备份 ZIP 单个条目超过大小限制：$normalizedName"
                    }
                    check(totalBytes <= limits.maxTotalBytes) { "备份 ZIP 解压总大小超过限制" }
                }
            }
        }
        check(entryCount > 0) { "备份文件不是有效的 ZIP 压缩包或为空" }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        false
    }

    private fun normalizeEntryName(rawName: String): String {
        check(rawName.isNotBlank() && '\u0000' !in rawName) {
            "备份 ZIP 条目名称无效"
        }
        check(!rawName.startsWith('/') && !rawName.startsWith('\\')) {
            "备份 ZIP 不允许绝对路径：$rawName"
        }
        check(!Regex("^[A-Za-z]:").containsMatchIn(rawName.replace('\\', '/'))) {
            "备份 ZIP 不允许盘符路径：$rawName"
        }
        val normalized = rawName.replace('\\', '/')
        val segments = normalized.split('/').filter { it.isNotBlank() }
        check(segments.isNotEmpty() && segments.none { it == "." || it == ".." }) {
            "备份 ZIP 条目路径无效：$rawName"
        }
        return segments.joinToString("/")
    }
}
