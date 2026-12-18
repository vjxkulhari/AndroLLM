package com.modelflow.feature.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.modelflow.core.database.ChatDao
import com.modelflow.core.model.ChatMessage
import com.modelflow.core.network.ImageFailure
import com.modelflow.core.network.ImageProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

class ChatImageMedia @Inject constructor(private val chat: ChatDao) {
    suspend fun validate(bytes: ByteArray): String = withContext(Dispatchers.IO) {
        val opts = options(bytes, 64)
        val test = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: throw ImageFailure(ImageProblem.INVALID)
        test.recycle()
        opts.outMimeType
    }

    private fun options(bytes: ByteArray, maxSide: Int): BitmapFactory.Options {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outMimeType !in setOf("image/png", "image/jpeg", "image/webp") ||
            opts.outWidth < 1 || opts.outHeight < 1) throw ImageFailure(ImageProblem.INVALID)
        val side = maxOf(opts.outWidth, opts.outHeight)
        if (side > 16384 || opts.outWidth.toLong() * opts.outHeight > 64_000_000)
            throw ImageFailure(ImageProblem.TOO_LARGE)
        opts.inJustDecodeBounds = false
        while (side / opts.inSampleSize > maxSide) opts.inSampleSize *= 2
        return opts
    }

    suspend fun original(message: ChatMessage): ByteArray = withContext(Dispatchers.IO) {
        message.image?.memory?.let { return@withContext it }
        val chunks = chat.imageChunks(message.id)
        if (chunks.isEmpty()) throw ImageFailure(ImageProblem.STORAGE)
        val bytes = ByteArray(chunks.sumOf { it.bytes.size })
        var offset = 0
        chunks.forEach {
            it.bytes.copyInto(bytes, offset)
            offset += it.bytes.size
        }
        bytes
    }

    suspend fun preview(message: ChatMessage): Bitmap? = withContext(Dispatchers.IO) {
        val bytes = original(message)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options(bytes, 1280))
    }
}
