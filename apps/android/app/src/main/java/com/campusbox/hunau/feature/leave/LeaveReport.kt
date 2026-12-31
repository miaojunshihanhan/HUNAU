package com.campusbox.hunau.feature.leave

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import android.content.ContentResolver
import android.content.ContentValues
import android.provider.MediaStore
import com.campusbox.hunau.core.session.CampusException
import okhttp3.ResponseBody
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import java.io.IOException

internal fun reportFormat(body: ResponseBody): Pair<String,String> {
    val source = body.source()
    return when {
        source.rangeEquals(0, "%PDF-".encodeUtf8()) -> "pdf" to "application/pdf"
        source.rangeEquals(0, "89504e470d0a1a0a".decodeHex()) -> "png" to "image/png"
        source.rangeEquals(0, "ffd8ff".decodeHex()) -> "jpg" to "image/jpeg"
        source.rangeEquals(0, "504b0304".decodeHex()) &&
            body.contentType()?.subtype == "vnd.openxmlformats-officedocument.wordprocessingml.document" ->
            "docx" to body.contentType().toString()
        else -> throw CampusException("学工系统未返回可识别的请假条文件，请检查审批状态")
    }
}

internal fun saveReportImages(context: Context, body: ResponseBody) {
    if (reportFormat(body).first != "pdf") throw CampusException("学校未返回 PDF 请假条，无法转换图片")
    val resolver = context.contentResolver
    val images = mutableListOf<Uri>()
    val temp = File.createTempFile("leave-", ".pdf", context.cacheDir)
    val stamp = System.currentTimeMillis()
    try {
        temp.outputStream().use { body.byteStream().copyTo(it) }
        ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { pdf ->
                if (pdf.pageCount == 0) throw IOException()
                repeat(pdf.pageCount) { index ->
                    pdf.openPage(index).use { page ->
                        val values = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, "请假条_${stamp}_${index + 1}.png")
                            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/HUNAU")
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                            ?: throw IOException()
                        images.add(uri)
                        val scale = 2400.0 / maxOf(page.width, page.height)
                        val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1),
                            (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            resolver.openOutputStream(uri)?.use {
                                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException()
                            } ?: throw IOException()
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            }
        }
        val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        images.forEach { if (resolver.update(it, ready, null, null) != 1) throw IOException() }
    } catch (e: Exception) {
        images.forEach { uri -> runCatching { resolver.delete(uri, null, null) } }
        throw CampusException("请假条图片保存失败，请检查 PDF 和存储空间", cause = e)
    } finally {
        temp.delete()
    }
}

internal fun saveReport(resolver: ContentResolver, body: ResponseBody) {
    val (extension, mime) = reportFormat(body)
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "请假条_${System.currentTimeMillis()}.$extension")
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: throw CampusException("无法创建请假条文件")
    var published = false
    try {
        val size = resolver.openOutputStream(uri)?.use { body.byteStream().copyTo(it) }
            ?: throw IOException()
        if (body.contentLength() >= 0 && size != body.contentLength()) throw IOException()
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        if (resolver.update(uri, values, null, null) != 1) throw IOException()
        published = true
    } catch (e: IOException) {
        throw CampusException("请假条保存失败，请检查网络和存储空间")
    } finally {
        if (!published) runCatching { resolver.delete(uri, null, null) }
    }
}
