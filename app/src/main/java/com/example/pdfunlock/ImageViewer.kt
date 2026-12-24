package com.example.pdfunlock

import android.app.WallpaperManager
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX_SIDE = 4096
private const val MAX_IMAGE_ZOOM = 8f

/** Zoom and position of the picture on screen; the wallpaper is cut from what is visible. */
internal class ImageViewState {
    var zoom by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)
    var viewport by mutableStateOf(IntSize.Zero)

    fun reset() {
        zoom = 1f
        offset = Offset.Zero
    }
}

/** Reads a picture, scaled down if very large, turned the right way up. */
internal fun loadImage(cr: ContentResolver, uri: Uri): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
        ?: error("This picture can’t be read on this phone")

    // the HEIF decoder already applies the rotation
    val type = bounds.outMimeType ?: ""
    if (type.contains("hei")) return bmp
    val orientation = try {
        cr.openInputStream(uri)!!.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
        }
    } catch (_: Exception) {
        1
    }
    val m = Matrix()
    when (orientation) {
        2 -> m.postScale(-1f, 1f)
        3 -> m.postRotate(180f)
        4 -> m.postScale(1f, -1f)
        5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }
        6 -> m.postRotate(90f)
        7 -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        8 -> m.postRotate(270f)
        else -> return bmp
    }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
}

internal fun rotate90(bmp: Bitmap): Bitmap =
    Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(90f) }, true)

/** Cuts the visible part, trims it to the screen shape and scales it to screen size. */
private fun wallpaperBitmap(bmp: Bitmap, state: ImageViewState): Bitmap {
    val vw = state.viewport.width.toFloat()
    val vh = state.viewport.height.toFloat()
    if (vw <= 0f || vh <= 0f) return bmp
    val s = min(vw / bmp.width, vh / bmp.height) * state.zoom
    val left = vw / 2 + state.offset.x - bmp.width * s / 2
    val top = vh / 2 + state.offset.y - bmp.height * s / 2
    var x0 = max(0f, -left / s)
    var y0 = max(0f, -top / s)
    var w = min(bmp.width.toFloat(), (vw - left) / s) - x0
    var h = min(bmp.height.toFloat(), (vh - top) / s) - y0

    val screen = vw / vh
    if (w / h > screen) {
        val nw = h * screen
        x0 += (w - nw) / 2
        w = nw
    } else {
        val nh = w / screen
        y0 += (h - nh) / 2
        h = nh
    }
    val x = x0.toInt().coerceIn(0, bmp.width - 1)
    val y = y0.toInt().coerceIn(0, bmp.height - 1)
    val cut = Bitmap.createBitmap(
        bmp, x, y,
        w.roundToInt().coerceIn(1, bmp.width - x),
        h.roundToInt().coerceIn(1, bmp.height - y)
    )
    return Bitmap.createScaledBitmap(cut, state.viewport.width, state.viewport.height, true)
}

/** [which] is WallpaperManager.FLAG_SYSTEM, FLAG_LOCK or both. Call off the main thread. */
internal fun putWallpaper(context: Context, bmp: Bitmap, state: ImageViewState, which: Int): String =
    try {
        val wm = WallpaperManager.getInstance(context)
        if (!wm.isWallpaperSupported || !wm.isSetWallpaperAllowed) {
            "This device doesn’t allow changing the wallpaper"
        } else if (wm.setBitmap(wallpaperBitmap(bmp, state), null, true, which) == 0) {
            "Couldn’t set wallpaper"
        } else {
            "Wallpaper set"
        }
    } catch (e: Throwable) {
        "Couldn’t set wallpaper: ${e.message}"
    }

@Composable
internal fun ImageViewer(
    bmp: Bitmap,
    state: ImageViewState,
    p: Palette,
    rotateBottom: Dp,
    onRotate: () -> Unit,
    onCrop: () -> Unit,
    onEdit: () -> Unit,
    onSave: (() -> Unit)?
) {
    val image = remember(bmp) { bmp.asImageBitmap() }

    fun apply(newZoom: Float, centroid: Offset, pan: Offset) {
        val vw = state.viewport.width.toFloat()
        val vh = state.viewport.height.toFloat()
        val nz = newZoom.coerceIn(1f, MAX_IMAGE_ZOOM)
        val c = centroid - Offset(vw / 2, vh / 2)
        val moved = c - (c - state.offset) * (nz / state.zoom) + pan
        val s = min(vw / bmp.width, vh / bmp.height) * nz
        val mx = max(0f, (bmp.width * s - vw) / 2)
        val my = max(0f, (bmp.height * s - vh) / 2)
        state.zoom = nz
        state.offset = Offset(moved.x.coerceIn(-mx, mx), moved.y.coerceIn(-my, my))
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .onSizeChanged { state.viewport = it; state.reset() }
                .pointerInput(bmp) {
                    detectTapGestures(onDoubleTap = { pos ->
                        if (state.zoom > 1.05f) state.reset() else apply(2.5f, pos, Offset.Zero)
                    })
                }
                .pointerInput(bmp) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        apply(state.zoom * zoom, centroid, pan)
                    }
                }
        ) {
            Image(
                bitmap = image,
                contentDescription = "Picture",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = state.zoom
                    scaleY = state.zoom
                    translationX = state.offset.x
                    translationY = state.offset.y
                }
            )
        }
        Row(
            Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = rotateBottom),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val dim = Color(0xCC1A1B3C)
            if (onSave != null) Pill("Save", p, tint = dim, onClick = onSave)
            Pill("Edit", p, tint = dim, onClick = onEdit)
            Pill("Crop", p, tint = dim, onClick = onCrop)
            Pill("Rotate", p, tint = dim, onClick = onRotate)
        }
    }
}

@Composable
internal fun WallpaperDialog(p: Palette, onPick: (Int) -> Unit, onCancel: () -> Unit) {
    Dialog(onDismissRequest = onCancel) {
        val shape = RoundedCornerShape(28.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(p.frost.copy(alpha = 1f))
                .border(1.dp, p.rim, shape)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Set as wallpaper", color = p.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("The part you see on screen is used.", color = p.inkSoft, fontSize = 12.sp)
            val full = Modifier.fillMaxWidth()
            Pill("Home screen", p, full) { onPick(WallpaperManager.FLAG_SYSTEM) }
            Pill("Lock screen", p, full) { onPick(WallpaperManager.FLAG_LOCK) }
            Pill("Both", p, full) { onPick(WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK) }
            Pill("Cancel", p, full) { onCancel() }
        }
    }
}
