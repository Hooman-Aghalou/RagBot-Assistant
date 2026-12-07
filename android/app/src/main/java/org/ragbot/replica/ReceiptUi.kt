package org.ragbot.replica

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ReceiptFileProvider : FileProvider()

internal enum class ReceiptStatus(val color: Color) {
    SUCCESS(ServiceGreen),
    FAILED(Color(0xFFB3261E)),
    UNKNOWN(Color(0xFF666666)),
}

internal val FundingOutcome.receiptStatus: ReceiptStatus
    get() = when (this) {
        FundingOutcome.SUCCESS, FundingOutcome.PENDING -> ReceiptStatus.SUCCESS
        FundingOutcome.FAILED -> ReceiptStatus.FAILED
        FundingOutcome.UNKNOWN -> ReceiptStatus.UNKNOWN
    }

private val PaperBackground = Color(0xFFFBFBFB)

@Composable
internal fun ShareableReceipt(
    title: String,
    status: ReceiptStatus,
    rows: List<Pair<String, String>>,
    trace: String,
    shareTag: String,
    shareLabel: String,
    onUnavailable: (String) -> Unit,
    titleModifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    ReceiptPaper(
        title, status, rows, trace,
        modifier = Modifier.drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        },
        titleModifier = titleModifier,
    )
    Button(
        onClick = {
            scope.launch {
                try {
                    val bitmap = layer.toImageBitmap().asAndroidBitmap()
                    val intent = withContext(Dispatchers.IO) { receiptShareIntent(context, bitmap) }
                    context.startActivity(Intent.createChooser(intent, shareLabel))
                } catch (_: IOException) {
                    onUnavailable(shareLabel)
                } catch (_: ActivityNotFoundException) {
                    onUnavailable(shareLabel)
                }
            }
        },
        Modifier.fillMaxWidth().testTag(shareTag),
    ) {
        Text(shareLabel)
    }
}

private fun receiptShareIntent(context: Context, bitmap: Bitmap): Intent {
    val directory = File(context.cacheDir, "receipts")
    directory.mkdirs()
    val file = File.createTempFile("receipt-", ".png", directory)
    try {
        file.outputStream().use { output ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                throw IOException("Could not encode receipt")
            }
        }
    } catch (error: IOException) {
        file.delete()
        throw error
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.receipts", file)
    return Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, "رسید", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

@Composable
private fun ReceiptPaper(
    title: String,
    status: ReceiptStatus,
    rows: List<Pair<String, String>>,
    trace: String?,
    modifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth().testTag("receipt-paper").background(PaperBackground).padding(5.dp)
            .receiptEdge(status).padding(horizontal = 20.dp, vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ReceiptStatusMark(status)
        Text(
            title, titleModifier,
            color = status.color, fontSize = 17.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        ReceiptWatermark()
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            rows.forEach { (label, value) -> ReceiptRow(label, value) }
        }
        if (trace != null) {
            ReceiptWatermark()
            ReceiptRow("شماره پیگیری", trace)
        }
        if (BuildConfig.PRIVATE_RESOURCES) {
            ReplicaIcon(
                "replica_card_logo", "▣", Modifier.width(100.dp).height(32.dp), Color(0xFF236063),
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("بانک کارآفرین", color = Color(0xFF236063), fontWeight = FontWeight.Bold)
                Text("KARAFARIN BANK", color = Color(0xFF236063), fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun ReceiptWatermark() {
    Text(
        "KARAFARIN BANK * KARAFARIN BANK * KARAFARIN BANK * KARAFARIN BANK *",
        Modifier.fillMaxWidth(),
        color = Color(0xFFCECECE), fontSize = 8.sp, fontWeight = FontWeight.Bold,
        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
        style = TextStyle(textDirection = TextDirection.Ltr),
    )
}

@Composable
private fun ReceiptRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(.32f), color = Color(0xFF242424), fontSize = 14.sp)
        Text(
            value,
            Modifier.weight(.68f),
            color = Color(0xFF242424), fontSize = 14.sp, textAlign = TextAlign.Left,
            style = TextStyle(textDirection = TextDirection.ContentOrLtr),
        )
    }
}

@Composable
private fun ReceiptStatusMark(status: ReceiptStatus) {
    Canvas(Modifier.size(30.dp)) {
        val stroke = 2.5.dp.toPx()
        fun point(x: Float, y: Float) = Offset(size.width * x, size.height * y)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(status.color, point(x1, y1), point(x2, y2), stroke, StrokeCap.Round)
        drawCircle(status.color, radius = size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
        when (status) {
            ReceiptStatus.SUCCESS -> {
                line(.31f, .52f, .43f, .64f)
                line(.43f, .64f, .68f, .38f)
            }
            ReceiptStatus.FAILED -> {
                line(.36f, .36f, .64f, .64f)
                line(.36f, .64f, .64f, .36f)
            }
            ReceiptStatus.UNKNOWN -> line(.36f, .5f, .64f, .5f)
        }
    }
}

private fun Modifier.receiptEdge(status: ReceiptStatus): Modifier = drawWithCache {
    val width = size.width
    val height = size.height
    val radius = 16.dp.toPx()
    val inset = 1.dp.toPx()
    val scallopDepth = 8.dp.toPx()
    val scallops = (width / 27.dp.toPx()).toInt().coerceAtLeast(1)
    val wave = (width - 2 * inset) / scallops
    val border = Path().apply {
        moveTo(inset, height)
        lineTo(inset, radius)
        quadraticTo(inset, inset, radius, inset)
        lineTo(width - radius, inset)
        quadraticTo(width - inset, inset, width - inset, radius)
        lineTo(width - inset, height)
        repeat(scallops) { index ->
            val start = width - inset - index * wave
            cubicTo(
                start - wave * .3f, height,
                start - wave * .2f, height - scallopDepth,
                start - wave / 2, height - scallopDepth,
            )
            cubicTo(
                start - wave * .8f, height - scallopDepth,
                start - wave * .7f, height,
                start - wave, height,
            )
        }
        close()
    }
    val topColor = if (status == ReceiptStatus.SUCCESS) HomeGreen else status.color
    val edgeColor = Brush.verticalGradient(
        colors = listOf(topColor, topColor.copy(alpha = 0f)),
        endY = 100.dp.toPx(),
    )
    val stroke = Stroke(1.5.dp.toPx())
    onDrawBehind {
        translate(top = 2.dp.toPx()) { drawPath(border, Color(0xFFECECEC)) }
        drawPath(border, Color.White)
        drawPath(border, edgeColor, style = stroke)
    }
}
