package io.legado.app.utils

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import io.legado.app.R
import io.legado.app.constant.AppConst
import java.io.IOException
import java.util.Date

object ImageSaveUtils {

    /**
     * 使用 MediaStore 保存图片到系统相册
     * @param context Context
     * @param byteArray 图片数据（JPG/PNG 的 byte[]）
     * @param prefix 文件名前缀，默认 "IMG_"
     * @param folderName 相册下的子文件夹，默认 "Legado"
     */
    fun saveImageToGallery(
        context: Context,
        byteArray: ByteArray,
        prefix: String = "IMG_",
        folderName: String = "Legado"
    ): Boolean {
        return try {
            saveImageToGalleryOrThrow(context, byteArray, prefix, folderName)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    /**
     * 使用 MediaStore 保存图片到系统相册，并在插入或写入失败时抛出真实异常。
     *
     * 面向用户的文案统一走资源（异常消息会直接展示），原始异常保留为 cause。
     */
    @Throws(IOException::class)
    fun saveImageToGalleryOrThrow(
        context: Context,
        byteArray: ByteArray,
        prefix: String = "IMG_",
        folderName: String = "Legado"
    ) {
        val fileName = prefix + AppConst.fileNameFormat.format(Date()) + ".jpg"

        val contentValues = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Android10以上指定相对路径
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$folderName")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val resolver = context.contentResolver
        val failureMessage = context.getString(R.string.save_image_failed)
        var uri: Uri? = null
        try {
            val inserted = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                ?: throw IOException(failureMessage)
            uri = inserted
            val outputStream = resolver.openOutputStream(inserted)
                ?: throw IOException(failureMessage)
            outputStream.use { it.write(byteArray) }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                contentValues.clear()
                contentValues.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(inserted, contentValues, null, null)
            }
        } catch (e: Exception) {
            uri?.let { runCatching { resolver.delete(it, null, null) } }
            if (e is IOException) throw e
            throw IOException(failureMessage, e)
        }
    }
}
