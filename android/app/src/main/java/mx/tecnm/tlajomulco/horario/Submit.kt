package mx.tecnm.tlajomulco.horario

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

// MARK: Portadas (mismo diseño y medidas que en iOS, Submit.swift)

enum class CoverStyle(val title: String) {
    None("Sin portada"), Institutional("Institucional"), Classic("Clásica"), Modern("Moderna"), Side("Lateral"), Simple("Sencilla")
}

/** Datos de la portada; salen de TecTlajo y el alumno los puede corregir antes de enviar. */
data class CoverInfo(
    val student: String = "", val control: String = "", val career: String = "", val course: String = "",
    val teacher: String = "", val title: String = "", val comment: String = "", val date: Long = System.currentTimeMillis(),
) {
    val dateText: String get() = Instant.ofEpochMilli(date).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(es))
}

private const val PAGE_W = 612f   // carta, en puntos
private const val PAGE_H = 792f
private const val GREEN = 0xFF2D6A5A.toInt()
private const val YELLOW = 0xFFE2B13C.toInt()
private const val INK = 0xFF1D2925.toInt()
private const val SOFT = 0xFF56665F.toInt()
private const val MINT = 0xFFE4F2EC.toInt()
private const val SCHOOL = "INSTITUTO TECNOLÓGICO DE TLAJOMULCO"

private enum class W { Regular, Semi, Bold, Italic }

/** Escribe un texto que se ajusta al ancho dado y regresa cuánto alto ocupó. */
private fun Canvas.text(s: String, size: Float, color: Int, x: Float, y: Float, width: Float,
                        weight: W = W.Regular, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL): Float {
    if (s.isEmpty()) return 0f
    val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = when (weight) {
            W.Bold -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            W.Semi -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            W.Italic -> Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
            W.Regular -> Typeface.SANS_SERIF
        }
    }
    val l = StaticLayout.Builder.obtain(s, 0, s.length, p, width.toInt()).setAlignment(align).setIncludePad(false).build()
    save(); translate(x, y); l.draw(this); restore()
    return l.height.toFloat()
}

private val center = Layout.Alignment.ALIGN_CENTER
private val right = Layout.Alignment.ALIGN_OPPOSITE

private fun Canvas.rect(x: Float, y: Float, w: Float, h: Float, color: Int) =
    drawRect(x, y, x + w, y + h, Paint().apply { this.color = color })

/** Pega un logo respetando su proporción; se da el alto o el ancho. Regresa el tamaño que ocupó. */
private fun Canvas.logo(img: Bitmap, x: Float, y: Float, height: Float? = null, width: Float? = null, alpha: Float = 1f): Pair<Float, Float> {
    val r = img.width.toFloat() / img.height
    val (w, h) = if (height != null) height * r to height else (width ?: 100f) to (width ?: 100f) / r
    drawBitmap(img, null, RectF(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG).apply { this.alpha = (alpha * 255).toInt() })
    return w to h
}

private fun ratio(img: Bitmap) = img.width.toFloat() / img.height

private class Logos(ctx: Context) {
    val tecnm: Bitmap = BitmapFactory.decodeResource(ctx.resources, R.drawable.logo_tecnm)
    val ittj: Bitmap = BitmapFactory.decodeResource(ctx.resources, R.drawable.logo_ittj)
    val symbol: Bitmap = BitmapFactory.decodeResource(ctx.resources, R.drawable.logo_ittj_simbolo)
}
private var logos: Logos? = null
private fun logos(ctx: Context) = logos ?: Logos(ctx.applicationContext).also { logos = it }

/** Datos de la portada en renglones "Etiqueta / valor", sin los que van vacíos. */
private fun detailRows(i: CoverInfo) =
    listOf("Alumno" to i.student, "Número de control" to i.control, "Profesor" to i.teacher).filter { it.second.isNotEmpty() }

/** Etiqueta chica arriba y valor abajo; regresa la nueva altura. */
private fun Canvas.stacked(rows: List<Pair<String, String>>, x: Float, y0: Float, width: Float,
                           align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL, valueSize: Float = 15f, gap: Float = 14f): Float {
    var y = y0
    for ((k, v) in rows) {
        y += text(k.uppercase(), 9.5f, SOFT, x, y, width, W.Semi, align) + 2
        y += text(v, valueSize, INK, x, y, width, W.Semi, align) + gap
    }
    return y
}

/** Dibuja la portada en un lienzo de 612 x 792 (sirve igual para el PDF y para la miniatura). */
private fun Canvas.cover(ctx: Context, style: CoverStyle, i: CoverInfo) {
    val l = logos(ctx)
    val place = "Tlajomulco de Zúñiga, Jalisco · ${i.dateText}"
    when (style) {
        CoverStyle.None -> return

        // Encabezado con los dos logos, todo centrado y los datos abajo con etiqueta: la portada escolar de siempre.
        CoverStyle.Institutional -> {
            logo(l.tecnm, 48f, 42f, height = 56f)
            logo(l.symbol, 564f - 66f * ratio(l.symbol), 38f, height = 66f)
            rect(48f, 120f, 516f, 2.5f, GREEN); rect(48f, 125f, 516f, 1f, YELLOW)
            var y = 150f
            y += text(SCHOOL, 15f, INK, 48f, y, 516f, W.Bold, center) + 4
            text(i.career, 12f, SOFT, 48f, y, 516f, align = center)
            y = 300f
            y += text(i.course.uppercase(), 13f, GREEN, 70f, y, 472f, W.Semi, center) + 12
            text(i.title, 28f, INK, 70f, y, 472f, W.Bold, center)
            y = 545f
            for ((k, v) in detailRows(i)) {
                val h = text("$k:", 12f, SOFT, 120f, y + 1, 140f, W.Bold)
                y += maxOf(h, text(v, 13f, INK, 262f, y, 250f)) + 10
            }
            text(i.comment, 12f, SOFT, 120f, y + 6, 392f, W.Italic)
            text(place, 11f, SOFT, 48f, 730f, 516f, align = center)
        }

        // Marco doble verde y amarillo, logo TecNM arriba y el símbolo del ITTJ como marca de agua.
        CoverStyle.Classic -> {
            drawRect(24f, 24f, 588f, 768f, Paint().apply { color = GREEN; this.style = Paint.Style.STROKE; strokeWidth = 3f })
            drawRect(32f, 32f, 580f, 760f, Paint().apply { color = YELLOW; this.style = Paint.Style.STROKE; strokeWidth = 1f })
            logo(l.symbol, 141f, 255f, width = 330f, alpha = 0.07f)
            val t = logo(l.tecnm, 206f, 60f, width = 200f)
            var y = 60f + t.second + 18
            y += text(SCHOOL, 14f, INK, 60f, y, 492f, W.Bold, center) + 3
            text(i.career, 12f, SOFT, 60f, y, 492f, align = center)
            y = 330f
            y += text(i.title, 28f, INK, 76f, y, 460f, W.Bold, center) + 12
            text(i.course, 17f, GREEN, 76f, y, 460f, align = center)
            val end = stacked(detailRows(i), 76f, 545f, 460f, center, 14f, 10f)
            text(i.comment, 12f, SOFT, 76f, end + 2, 460f, W.Italic, center)
            text(place, 11f, SOFT, 60f, 722f, 492f, align = center)
        }

        // Franja blanca con logos, banda verde con materia y título, y los datos abajo.
        CoverStyle.Modern -> {
            logo(l.tecnm, 48f, 30f, height = 48f)
            logo(l.symbol, 564f - 56f * ratio(l.symbol), 26f, height = 56f)
            rect(0f, 104f, 612f, 290f, GREEN); rect(0f, 394f, 612f, 8f, YELLOW)
            var y = 150f
            y += text(i.course.uppercase(), 13f, Color.argb(217, 255, 255, 255), 56f, y, 500f, W.Semi) + 12
            text(i.title, 32f, Color.WHITE, 56f, y, 500f, W.Bold)
            val end = stacked(detailRows(i) + ("Fecha" to i.dateText), 56f, 440f, 500f)
            text(i.comment, 12f, SOFT, 56f, end + 2, 500f)
            text("Instituto Tecnológico de Tlajomulco · TecNM" + if (i.career.isEmpty()) "" else " · ${i.career}", 10f, SOFT, 56f, 744f, 500f)
        }

        // Columna verde clara a la izquierda con los logos; el texto a la derecha.
        CoverStyle.Side -> {
            rect(0f, 0f, 172f, 792f, MINT); rect(172f, 0f, 4f, 792f, GREEN)
            logo(l.ittj, 26f, 48f, width = 120f)
            logo(l.tecnm, 21f, 690f, width = 130f)
            var y = 70f
            y += text("Instituto Tecnológico de Tlajomulco", 14f, GREEN, 210f, y, 352f, W.Bold) + 3
            text(i.career, 11f, SOFT, 210f, y, 352f)
            y = 270f
            y += text(i.course.uppercase(), 12f, SOFT, 210f, y, 352f, W.Semi) + 10
            y += text(i.title, 30f, INK, 210f, y, 352f, W.Bold) + 16
            rect(210f, y, 56f, 4f, YELLOW)
            val end = stacked(detailRows(i), 210f, 520f, 352f)
            text(i.comment, 12f, SOFT, 210f, end + 2, 352f)
            text(place, 10.5f, SOFT, 210f, 735f, 352f)
        }

        // Sin logos: lo mínimo para identificar el trabajo.
        CoverStyle.Simple -> {
            text("TecNM campus Tlajomulco", 11f, SOFT, 72f, 60f, 300f)
            text(i.dateText, 11f, SOFT, 300f, 60f, 240f, align = right)
            var y = 250f
            y += text(i.title, 28f, INK, 72f, y, 468f, W.Bold) + 10
            y += text(i.course, 16f, GREEN, 72f, y, 468f) + 22
            rect(72f, y, 60f, 3f, GREEN)
            y += 24
            for ((k, v) in detailRows(i)) y += text("$k: $v", 13f, INK, 72f, y, 468f) + 8
            text(i.comment, 12f, SOFT, 72f, y + 10, 468f)
        }
    }
}

/** La portada como imagen; `scale` 2 para el PDF (nítida al imprimir), 0.5 para la miniatura. */
private fun coverBitmap(ctx: Context, style: CoverStyle, info: CoverInfo, scale: Float): Bitmap {
    val b = Bitmap.createBitmap((PAGE_W * scale).toInt(), (PAGE_H * scale).toInt(), Bitmap.Config.ARGB_8888)
    Canvas(b).apply { drawColor(Color.WHITE); scale(scale, scale); cover(ctx, style, info) }
    return b
}

// MARK: PDF

/**
 * PDF tamaño carta con una imagen JPEG por página. Se escribe a mano porque PdfDocument de Android guarda las
 * fotos sin comprimir y el PDF pasaría el límite de la plataforma. La portada va como imagen a página completa.
 */
private fun writePdf(file: File, pages: List<Pair<Bitmap, Boolean>>) {
    val out = ByteArrayOutputStream()
    val offsets = mutableListOf<Int>()
    fun obj(head: String, stream: ByteArray? = null) {
        offsets += out.size()
        out.write("${offsets.size} 0 obj\n$head\n".toByteArray())
        if (stream != null) { out.write("stream\n".toByteArray()); out.write(stream); out.write("\nendstream\n".toByteArray()) }
        out.write("endobj\n".toByteArray())
    }
    out.write("%PDF-1.4\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1))
    obj("<< /Type /Catalog /Pages 2 0 R >>")
    obj("<< /Type /Pages /Kids [${pages.indices.joinToString(" ") { "${3 + it * 3} 0 R" }}] /Count ${pages.size} >>")
    pages.forEachIndexed { k, (bmp, full) ->
        val n = 3 + k * 3
        val jpg = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, if (full) 90 else 70, it) }.toByteArray()
        val margin = if (full) 0f else 24f
        val s = minOf((PAGE_W - 2 * margin) / bmp.width, (PAGE_H - 2 * margin) / bmp.height)
        val w = bmp.width * s; val h = bmp.height * s
        val content = "q %.2f 0 0 %.2f %.2f %.2f cm /Im0 Do Q".format(java.util.Locale.US, w, h, (PAGE_W - w) / 2, (PAGE_H - h) / 2).toByteArray()
        obj("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /XObject << /Im0 ${n + 2} 0 R >> >> /Contents ${n + 1} 0 R >>")
        obj("<< /Length ${content.size} >>", content)
        obj("<< /Type /XObject /Subtype /Image /Width ${bmp.width} /Height ${bmp.height} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${jpg.size} >>", jpg)
    }
    val xref = out.size()
    out.write("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n".toByteArray())
    offsets.forEach { out.write("%010d 00000 n \n".format(it).toByteArray()) }
    out.write("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n".toByteArray())
    file.writeBytes(out.toByteArray())
}

private fun makePdf(ctx: Context, pages: List<Bitmap>, cover: CoverStyle, info: CoverInfo, name: String): File {
    val file = File(File(ctx.cacheDir, "archivos").apply { mkdirs() }, name)
    val all = (if (cover == CoverStyle.None) emptyList() else listOf(coverBitmap(ctx, cover, info, 2f) to true)) + pages.map { it to false }
    writePdf(file, all)
    return file
}

/** Fotos más ligeras: a lo mucho 1800 px y derechas según el EXIF, para que el PDF no pase el límite de la plataforma. */
private fun loadPhoto(ctx: Context, uri: Uri): Bitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            val s = minOf(1f, 1800f / maxOf(info.size.width, info.size.height))
            d.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1800) sample *= 2
        val b = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }!!
        val turn = ctx.contentResolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f
            }
        } ?: 0f
        val s = minOf(1f, 1800f / maxOf(b.width, b.height))
        Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postScale(s, s); postRotate(turn) }, true)
    }
}.getOrNull()

/** Copia un archivo elegido a la app: el original puede estar en Drive o en otra app. */
private fun copyPicked(ctx: Context, uri: Uri): File? = runCatching {
    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: "archivo"
    val dest = File(File(ctx.cacheDir, "archivos").apply { mkdirs() }, name.replace('/', '_'))
    ctx.contentResolver.openInputStream(uri)!!.use { i -> dest.outputStream().use { i.copyTo(it) } }
    dest
}.getOrNull()

/** Nombre de archivo válido: sin / \ : * ? " < > |. */
private fun safeName(s: String): String =
    s.split(Regex("""[/\\:*?"<>|\n]""")).joinToString(" ").trim().ifEmpty { "Tarea" }.take(80)

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

// MARK: Entregar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubmitScreen(store: Store, task: TaskItem, info: AssignmentInfo, onClose: (sent: Boolean) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val a = info.assignment
    val pages = remember { mutableStateListOf<Bitmap>() }
    val files = remember { mutableStateListOf<File>() }
    var cover by remember { mutableStateOf(CoverStyle.None) }
    var coverInfo by remember {
        val (student, control) = TecTlajo.profile(ctx)
        mutableStateOf(CoverInfo(student, control, info.career, task.course.orEmpty(), info.teachers, a.name))
    }
    var fileName by remember { mutableStateOf(safeName(a.name)) }
    var accept by remember { mutableStateOf(false) }
    var formats by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf(false) }
    val needsStatement = a.submissiondrafts == 1 && a.requiresubmissionstatement == 1
    val pdfName = safeName(fileName) + ".pdf"
    val count = (if (pages.isEmpty()) 0 else 1) + files.size

    fun addPhotos(uris: List<Uri>) = scope.launch {
        uris.forEach { u -> withContext(Dispatchers.IO) { loadPhoto(ctx, u) }?.let { pages += it } }
    }
    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK)
            addPhotos(GmsDocumentScanningResult.fromActivityResultIntent(r.data)?.pages.orEmpty().map { it.imageUri })
    }
    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { addPhotos(it) }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch { uris.forEach { u -> withContext(Dispatchers.IO) { copyPicked(ctx, u) }?.let { files += it } } }
    }
    fun scan() {
        val act = ctx.activity() ?: return
        // El escáner de Google recorta y endereza las hojas.
        GmsDocumentScanning.getClient(GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(false)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL).build())
            .getStartScanIntent(act)
            .addOnSuccessListener { scanLauncher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { error = "No se pudo abrir el escáner: ${it.message}" }
    }

    fun build(): List<File> =
        (if (pages.isEmpty()) emptyList() else listOf(makePdf(ctx, pages, cover, coverInfo, pdfName))) + files

    fun send() = scope.launch {
        busy = true; error = null
        try {
            val urls = withContext(Dispatchers.IO) { build() }
            if (a.maxFiles > 0 && urls.size > a.maxFiles)
                throw ApiError("Esta tarea acepta ${a.maxFiles} archivo${if (a.maxFiles == 1) "" else "s"} como máximo")
            val bytes = urls.sumOf { it.length() }
            if (a.maxBytes > 0 && bytes > a.maxBytes)
                throw ApiError("Pesa ${bytes / 1_048_576} MB y el límite es ${a.maxBytes / 1_048_576} MB. Quita algunas fotos.")
            submitAssignment(ctx, a, urls, accept)
            sent = true
        } catch (e: Exception) {
            error = e.message ?: "No se pudo enviar"
        }
        busy = false
    }

    BackHandler { onClose(sent) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Entregar", fontWeight = FontWeight.Bold) },
                  navigationIcon = { if (!sent) TextButton(onClick = { onClose(false) }) { Text("Cancelar") } })
    }) { pad ->
        if (sent) {
            Column(Modifier.padding(pad).fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center,
                   horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.CheckCircle, null, tint = T.c.primary, modifier = Modifier.size(72.dp))
                Text("¡Tarea entregada!", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                     modifier = Modifier.padding(top = 12.dp))
                Text("Ya está en TecTlajo. Puedes revisarla en la pantalla de la tarea.", color = T.c.inkSoft,
                     modifier = Modifier.padding(vertical = 12.dp))
                Button(onClick = { onClose(true) }) { Text("Listo") }
            }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Tu trabajo", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = T.c.inkSoft)
                    if (pages.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 6.dp)) {
                        itemsIndexed(pages) { i, p ->
                            Box {
                                Image(p.asImageBitmap(), "Página ${i + 1}", contentScale = ContentScale.Crop,
                                      modifier = Modifier.size(70.dp, 92.dp).clip(RoundedCornerShape(8.dp)))
                                IconButton(onClick = { pages.removeAt(i) }, modifier = Modifier.align(Alignment.TopEnd).size(28.dp)) {
                                    Icon(Icons.Filled.Close, "Quitar página ${i + 1}", tint = T.c.danger)
                                }
                            }
                        }
                    }
                    TextButton(onClick = ::scan) { Icon(Icons.Filled.DocumentScanner, null); Text("  Escanear hojas con la cámara") }
                    TextButton(onClick = { photoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Icon(Icons.Filled.PhotoLibrary, null); Text("  Elegir fotos")
                    }
                    TextButton(onClick = { fileLauncher.launch(arrayOf("*/*")) }) { Icon(Icons.Filled.AttachFile, null); Text("  Adjuntar archivo (PDF, Word…)") }
                    files.forEach { f ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.InsertDriveFile, null, tint = T.c.inkSoft)
                            Text("  ${f.name}", modifier = Modifier.weight(1f), maxLines = 1)
                            IconButton(onClick = { files.remove(f) }) { Icon(Icons.Filled.Close, "Quitar", tint = T.c.danger) }
                        }
                    }
                    Text(if (pages.isEmpty()) "Las fotos se juntan en un solo PDF, una por hoja."
                         else "${pages.size} foto${if (pages.size == 1) "" else "s"} → 1 PDF",
                         style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                }
            }

            if (pages.isNotEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Portada", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = T.c.inkSoft)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(CoverStyle.entries.size) { k ->
                                val s = CoverStyle.entries[k]
                                val on = cover == s
                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { cover = s }) {
                                    val shape = RoundedCornerShape(6.dp)
                                    val frame = Modifier.size(76.dp, 98.dp).clip(shape)
                                        .border(BorderStroke(if (on) 3.dp else 1.dp, if (on) T.c.primary else T.c.line), shape)
                                    if (s == CoverStyle.None) {
                                        Box(frame, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Block, null, tint = T.c.inkSoft) }
                                    } else {
                                        // Se dibuja fuera del hilo de la pantalla y se queda la anterior mientras llega la nueva:
                                        // antes, cada letra escrita en un campo redibujaba las 5 portadas y trababa el teclado.
                                        val thumb by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, s, coverInfo) {
                                            value = withContext(Dispatchers.Default) { coverBitmap(ctx, s, coverInfo, 0.5f).asImageBitmap() }
                                        }
                                        thumb?.let { Image(it, s.title, frame) } ?: Box(frame)
                                    }
                                    Text(s.title, style = MaterialTheme.typography.labelSmall,
                                         fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(top = 4.dp))
                                }
                            }
                        }
                        if (cover != CoverStyle.None) {
                            @Composable fun field(label: String, value: String, set: (String) -> Unit) =
                                OutlinedTextField(value, set, label = { Text(label) }, modifier = Modifier.fillMaxWidth())
                            field("Alumno", coverInfo.student) { coverInfo = coverInfo.copy(student = it) }
                            field("Número de control", coverInfo.control) { coverInfo = coverInfo.copy(control = it) }
                            field("Carrera", coverInfo.career) { coverInfo = coverInfo.copy(career = it) }
                            field("Materia", coverInfo.course) { coverInfo = coverInfo.copy(course = it) }
                            field("Profesor", coverInfo.teacher) { coverInfo = coverInfo.copy(teacher = it) }
                            field("Título de la tarea", coverInfo.title) { coverInfo = coverInfo.copy(title = it) }
                            DateTimeField(coverInfo.date, withTime = false) { coverInfo = coverInfo.copy(date = it) }
                            field("Comentario o integrantes (opcional)", coverInfo.comment) { coverInfo = coverInfo.copy(comment = it) }
                        }
                    }
                }
                item {
                    Column(Modifier.fillMaxWidth().card(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Nombre del archivo", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = T.c.inkSoft)
                        OutlinedTextField(fileName, { fileName = it }, singleLine = true, suffix = { Text(".pdf") }, modifier = Modifier.fillMaxWidth())
                        Box {
                            TextButton(onClick = { formats = true }) { Icon(Icons.Filled.TextFields, null); Text("  Usar un formato") }
                            DropdownMenu(formats, { formats = false }) {
                                DropdownMenuItem({ Text("Nombre de la tarea") }, { fileName = safeName(a.name); formats = false })
                                DropdownMenuItem({ Text("Tarea - Alumno") }, { fileName = safeName("${a.name} - ${coverInfo.student}"); formats = false })
                                DropdownMenuItem({ Text("NúmeroDeControl_Tarea") }, { fileName = safeName("${coverInfo.control}_${a.name}"); formats = false })
                            }
                        }
                        OutlinedButton(onClick = {
                            scope.launch {
                                try { openFile(ctx, withContext(Dispatchers.IO) { makePdf(ctx, pages, cover, coverInfo, pdfName) })?.let { error = it } }
                                catch (e: Exception) { error = e.message }
                            }
                        }) { Icon(Icons.Filled.Visibility, null); Text("  Ver el PDF") }
                        Text("Revisa en las indicaciones si el maestro pide un nombre especial.",
                             style = MaterialTheme.typography.bodySmall, color = T.c.inkSoft)
                    }
                }
            }

            if (needsStatement) item {
                Row(Modifier.fillMaxWidth().card(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(accept, { accept = it })
                    Text(plainText(a.submissionstatement ?: "Confirmo que este trabajo es mío."), style = MaterialTheme.typography.bodySmall)
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (info.status.files.isNotEmpty()) Detail(Icons.Filled.Sync, "Reemplaza los archivos que ya subiste.")
                    error?.let { Text(it, color = T.c.danger, style = MaterialTheme.typography.bodySmall) }
                    Button(onClick = { send() }, enabled = !busy && count > 0 && (!needsStatement || accept), modifier = Modifier.fillMaxWidth()) {
                        Text(if (busy) "Enviando…" else "Enviar a TecTlajo", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
