package com.seojun.screentranslator

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class MangaDocumentTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun cachedDocuments() = context.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("manga-") }.map { it.name }.toSet()

    @Test fun cbzOrdersPagesAndDeletesTemporaryDocumentOnClose() {
        val file=File.createTempFile("test-book-",".cbz",context.cacheDir)
        val baseline=cachedDocuments()
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                for ((name,color) in listOf("page10.png" to Color.BLUE,"page2.png" to Color.RED)) {
                    zip.putNextEntry(ZipEntry(name))
                    val bitmap=Bitmap.createBitmap(100,200,Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                    bitmap.compress(Bitmap.CompressFormat.PNG,100,zip);bitmap.recycle();zip.closeEntry()
                }
            }
            MangaDocument.open(context,listOf(Uri.fromFile(file))).use { document ->
                assertEquals(2,document.count)
                val first=document.page(0);assertEquals(Color.RED,first.getPixel(50,50));first.recycle()
                val second=document.page(1);assertEquals(Color.BLUE,second.getPixel(50,50));second.recycle()
            }
            assertEquals(baseline,cachedDocuments())
        } finally { file.delete() }
    }

    @Test fun pdfRendersBothPagesAndClosesCache() {
        val file=File.createTempFile("test-book-",".pdf",context.cacheDir)
        val baseline=cachedDocuments()
        try {
            val pdf=PdfDocument()
            try {
                for (index in 0..1) {
                    val page=pdf.startPage(PdfDocument.PageInfo.Builder(200,300,index).create())
                    page.canvas.drawColor(if(index==0) Color.RED else Color.BLUE);pdf.finishPage(page)
                }
                file.outputStream().use { pdf.writeTo(it) }
            } finally { pdf.close() }
            MangaDocument.open(context,listOf(Uri.fromFile(file))).use { document ->
                assertEquals(2,document.count)
                val page=document.page(1);assertEquals(Color.BLUE,page.getPixel(50,50));page.recycle()
            }
            assertEquals(baseline,cachedDocuments())
        } finally { file.delete() }
    }

    @Test fun malformedArchiveDoesNotLeaveTemporaryCopy() {
        val file=File.createTempFile("test-bad-",".cbz",context.cacheDir)
        val baseline=cachedDocuments()
        try {
            file.writeText("not a ZIP")
            try { MangaDocument.open(context,listOf(Uri.fromFile(file))).use { fail("Malformed archive accepted") } }
            catch (_: java.util.zip.ZipException) { }
            assertEquals(baseline,cachedDocuments())
        } finally { file.delete() }
    }

    @Test fun oversizedInflatedPageIsRejectedBeforeDecoding() {
        val file=File.createTempFile("test-large-",".cbz",context.cacheDir)
        val baseline=cachedDocuments()
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("large.png"))
                val chunk=ByteArray(1024*1024)
                repeat(33) { zip.write(chunk) };zip.closeEntry()
            }
            MangaDocument.open(context,listOf(Uri.fromFile(file))).use { document ->
                try { document.page(0);fail("Oversized page accepted") } catch (_: IllegalArgumentException) { }
            }
            assertEquals(baseline,cachedDocuments())
        } finally { file.delete() }
    }
}

