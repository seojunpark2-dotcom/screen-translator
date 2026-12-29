package com.seojun.screentranslator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.ZipFile

/** Used only on the reader IO executor. Archive filenames are never extracted to disk. */
class MangaDocument private constructor(
    private val context: Context,
    private val images: List<Uri> = emptyList(),
    private val cached: File? = null,
    private val pdf: PdfRenderer? = null,
    private val zip: ZipFile? = null,
    private val entries: List<String> = emptyList()
) : AutoCloseable {
    val count: Int get() = pdf?.pageCount ?: if (zip != null) entries.size else images.size

    fun page(index: Int): Bitmap {
        require(index in 0 until count)
        pdf?.let { renderer ->
            return renderer.openPage(index).use { page ->
                val (w, h) = PageGeometry.decodeSize(page.width.coerceAtMost(100000) * 2, page.height.coerceAtMost(100000) * 2)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
        val source = if (zip != null) {
            val entry = zip.getEntry(entries[index]) ?: error("페이지가 없습니다.")
            require(entry.size <= MAX_PAGE_BYTES) { "압축된 페이지가 너무 큽니다." }
            val bytes = zip.getInputStream(entry).use { readBounded(it, MAX_PAGE_BYTES) }
            ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        } else if(images[index].scheme=="sample"){
            val language=images[index].host
            require(language=="en" || language=="ja")
            ImageDecoder.createSource(context.assets,"sample_manga/"+language+"/"+index.toString().padStart(2,'0')+".webp")
        } else ImageDecoder.createSource(context.contentResolver, images[index])
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val (w, h) = PageGeometry.decodeSize(info.size.width, info.size.height)
            decoder.setTargetSize(w, h)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    override fun close() {
        try { pdf?.close() } finally { try { zip?.close() } finally { cached?.delete() } }
    }

    companion object {
        private const val MAX_PAGE_BYTES = 32L * 1024 * 1024
        private const val MAX_DOCUMENT_BYTES = 256L * 1024 * 1024
        private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

        fun open(context: Context, uris: List<Uri>, folderImages: Map<Uri, String>? = null): MangaDocument {
            require(uris.isNotEmpty()) { "파일을 선택하세요." }
            fun name(uri: Uri): String = if (uri.scheme == "file") uri.lastPathSegment.orEmpty() else context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else ""
            }.orEmpty()
            if(uris.first().scheme=="sample"){
                val lang=uris.first().host
                require(lang=="en"||lang=="ja")
                return MangaDocument(context,images=List(13){uris.first()})
            }
            if (uris.size > 1 || folderImages != null) {
                // Only the directory picker has already filtered MIME types and read names in bulk.
                val named = if (folderImages != null) {
                    uris.map { it to folderImages.getValue(it) }
                } else {
                    require(uris.all { context.contentResolver.getType(it)?.startsWith("image/") == true }) { "여러 파일 선택은 이미지만 지원합니다." }
                    uris.map { it to name(it) }
                }
                return MangaDocument(context, images = named.sortedWith { a, b -> PageGeometry.pageOrder.compare(a.second, b.second) }.map { it.first })
            }
            val uri = uris.single()
            val type = context.contentResolver.getType(uri).orEmpty()
            val extension = name(uri).substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
            if (type.startsWith("image/") || extension in imageExtensions) return MangaDocument(context, images = uris)
            val isPdf = type == "application/pdf" || extension == "pdf"
            require(isPdf || extension in setOf("zip", "cbz") || type in setOf("application/zip", "application/x-cbz", "application/vnd.comicbook+zip")) {
                "이미지, PDF, ZIP/CBZ를 선택하세요. RAR/CBR는 지원하지 않습니다."
            }
            val file = File.createTempFile("manga-", ".document", context.cacheDir)
            var renderer: PdfRenderer? = null
            var archive: ZipFile? = null
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024); var total = 0L
                        while (true) {
                            val n = input.read(buffer); if (n < 0) break
                            total += n; require(total <= MAX_DOCUMENT_BYTES) { "문서가 256MB를 초과합니다. 나누어 가져오세요." }
                            output.write(buffer, 0, n)
                        }
                    }
                } ?: error("문서를 열 수 없습니다.")
                if (isPdf) {
                    val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                    renderer = try { PdfRenderer(descriptor) } catch (e: Exception) { descriptor.close(); throw e }
                    require(renderer.pageCount > 0) { "빈 PDF입니다." }
                    return MangaDocument(context, cached = file, pdf = renderer)
                }
                archive = ZipFile(file)
                require(archive.size() <= 20000) { "압축 파일에 항목이 너무 많습니다." }
                val entries = archive.entries().asSequence().filter {
                    !it.isDirectory && !it.name.startsWith("__MACOSX/") && it.name.substringAfterLast('.').lowercase(java.util.Locale.ROOT) in imageExtensions
                }.map { it.name }.sortedWith(PageGeometry.pageOrder).toList()
                require(entries.isNotEmpty()) { "압축 파일에 지원되는 이미지가 없습니다." }
                return MangaDocument(context, cached = file, zip = archive, entries = entries)
            } catch (e: Exception) {
                try { renderer?.close(); archive?.close() } finally { file.delete() }
                throw e
            }
        }

        private fun readBounded(input: InputStream, limit: Long): ByteArray {
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024); var total = 0L
            while (true) {
                val n = input.read(buffer); if (n < 0) break
                total += n; require(total <= limit) { "압축 해제된 페이지가 32MB를 초과합니다." }
                output.write(buffer, 0, n)
            }
            return output.toByteArray()
        }
    }
}
