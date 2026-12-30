package com.audiobook.reader.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Light = lightColorScheme(
    primary = Color(0xFF7A4A24), onPrimary = Color.White,
    primaryContainer = Color(0xFFF6DEC8), onPrimaryContainer = Color(0xFF2D1604),
    secondaryContainer = Color(0xFFF1E3D5), onSecondaryContainer = Color(0xFF2B1D10),
    background = Color(0xFFFCF8F3), onBackground = Color(0xFF221A13),
    surface = Color(0xFFFCF8F3), onSurface = Color(0xFF221A13),
    surfaceVariant = Color(0xFFEDE1D5), onSurfaceVariant = Color(0xFF5B4D40),
    surfaceContainer = Color(0xFFF5ECE2), surfaceContainerHigh = Color(0xFFF0E5D9),
    surfaceContainerHighest = Color(0xFFF1E3D5), outlineVariant = Color(0xFFDCCDBE),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFF0BC8D), onPrimary = Color(0xFF452408),
    primaryContainer = Color(0xFF5F3818), onPrimaryContainer = Color(0xFFFBDDC2),
    secondaryContainer = Color(0xFF43352A), onSecondaryContainer = Color(0xFFF1E0D0),
    background = Color(0xFF17120D), onBackground = Color(0xFFEDE1D6),
    surface = Color(0xFF17120D), onSurface = Color(0xFFEDE1D6),
    surfaceVariant = Color(0xFF4B4037), onSurfaceVariant = Color(0xFFD2C3B5),
    surfaceContainer = Color(0xFF241D17), surfaceContainerHigh = Color(0xFF2F2720),
    surfaceContainerHighest = Color(0xFF3A3028), outlineVariant = Color(0xFF55483D),
)

/** From this width on, such as an unfolded phone, screens use two pages side by side. */
val TWO_PAGES = 600.dp

@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)

/** The embedded cover, or the first letter of the title. */
@Composable
fun Cover(file: File, version: Any?, title: String, letterStyle: TextStyle, modifier: Modifier) {
    val image by produceState<ImageBitmap?>(null, file, version) {
        value = withContext(Dispatchers.IO) { decode(file) }
    }
    Box(
        modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text(title.take(1), style = letterStyle, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

private fun decode(file: File): ImageBitmap? {
    if (!file.exists()) return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, options)
    var sample = 1
    while (minOf(options.outWidth, options.outHeight) / (sample * 2) >= 500) sample *= 2
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}
