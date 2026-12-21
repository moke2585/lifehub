// minSdk 26 已支持 android.media.ExifInterface(InputStream)，不额外引入 exifinterface 依赖。
@file:Suppress("ExifInterface")

package com.lifehub.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import androidx.core.graphics.scale
import com.lifehub.aiharness.LlmImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.roundToInt

/**
 * 读取相册或文件里的图片，压缩为 JPEG 并转成 Base64，供模型作为图片输入。
 *
 * 统一限制最长边与质量，避免原图过大导致请求体超限、内存峰值过高或会话无法落盘。
 */
object AiImageLoader {

    const val MAX_EDGE_PX = 1024
    const val JPEG_QUALITY = 80
    const val RETRY_QUALITY = 65

    /** 压缩后单张 JPEG 字节上限；对应 Base64 长度低于 [LlmImage.MAX_BASE64_CHARS]。 */
    const val MAX_COMPRESSED_BYTES = 1_000_000

    fun load(context: Context, uri: Uri): Result<LlmImage> = runCatching {
        val source = context.contentResolver.openInputStream(uri)
            ?.use { it.readBytes() }
            ?: throw IOException("无法读取图片")
        if (source.isEmpty()) throw IOException("图片为空")
        encode(source)
    }

    internal fun encode(source: ByteArray): LlmImage {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) throw IOException("图片格式不支持")

        val options = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(width, height)
        }
        val decoded = BitmapFactory.decodeByteArray(source, 0, source.size, options)
            ?: throw IOException("图片解码失败")
        var oriented: Bitmap? = null
        var scaled: Bitmap? = null
        try {
            oriented = applyOrientation(decoded, readOrientation(source))
            scaled = scaleToMaxEdge(oriented)
            val jpeg = compressJpeg(scaled)
            val bytes = if (jpeg.size <= MAX_COMPRESSED_BYTES) {
                jpeg
            } else {
                compressJpeg(scaled, RETRY_QUALITY).takeIf { it.size <= MAX_COMPRESSED_BYTES }
                    ?: throw IOException("图片过大")
            }
            return LlmImage(
                mimeType = "image/jpeg",
                base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
            )
        } finally {
            listOfNotNull(decoded, oriented, scaled).distinct().forEach { bitmap ->
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        }
    }

    /** 解码小尺寸预览位图，用于输入框附件条与聊天气泡，控制内存占用。 */
    fun decodePreview(image: LlmImage, maxEdge: Int = 360): Bitmap? = runCatching {
        val bytes = Base64.decode(image.base64, Base64.DEFAULT)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }.getOrNull()

    internal fun computeInSampleSize(
        width: Int,
        height: Int,
        maxEdge: Int = MAX_EDGE_PX,
    ): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        while (width / sample > maxEdge || height / sample > maxEdge) {
            sample *= 2
        }
        return sample
    }

    private fun readOrientation(source: ByteArray): Int = runCatching {
        ExifInterface(ByteArrayInputStream(source))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }

            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }

            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun scaleToMaxEdge(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_EDGE_PX) return bitmap
        val scale = MAX_EDGE_PX.toFloat() / longest
        val targetWidth = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val targetHeight = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        return bitmap.scale(targetWidth, targetHeight, filter = true)
    }

    private fun compressJpeg(bitmap: Bitmap, quality: Int = JPEG_QUALITY): ByteArray {
        val output = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) {
            throw IOException("图片压缩失败")
        }
        return output.toByteArray()
    }
}
