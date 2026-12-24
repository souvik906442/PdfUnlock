package com.example.pdfunlock

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class Photo(val id: Long, val album: Long, val albumName: String) {
    val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
}

/** Which album is open; kept by the activity so that Back from a picture returns to the same place. */
internal class GalleryState {
    var album by mutableStateOf<Long?>(null)
    var selected by mutableStateOf<Set<Long>>(emptySet())
    // raised after a delete so the list is read again
    var version by mutableStateOf(0)
}

private val thumbs = object : LruCache<Long, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
    override fun sizeOf(key: Long, value: Bitmap) = value.byteCount
}

private fun needed(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 ->
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

// on Android 14 "selected photos only" also counts
private fun allowed(context: Context) =
    needed().any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/** All pictures, newest first. */
private fun queryPhotos(cr: ContentResolver): List<Photo> {
    val columns = arrayOf(
        MediaStore.Images.Media._ID,
        "bucket_id",
        "bucket_display_name"
    )
    val out = ArrayList<Photo>()
    cr.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, columns, null, null,
        MediaStore.Images.Media.DATE_MODIFIED + " DESC"
    )?.use { c ->
        while (c.moveToNext()) out.add(Photo(c.getLong(0), c.getLong(1), c.getString(2) ?: "Other"))
    }
    return out
}

private fun thumbnail(cr: ContentResolver, photo: Photo): Bitmap? = try {
    if (Build.VERSION.SDK_INT >= 29) {
        cr.loadThumbnail(photo.uri, Size(384, 384), null)
    } else {
        @Suppress("DEPRECATION")
        MediaStore.Images.Thumbnails.getThumbnail(
            cr, photo.id, MediaStore.Images.Thumbnails.MINI_KIND, BitmapFactory.Options()
        )
    }
} catch (_: Exception) {
    null
}

@Composable
private fun PhotoThumb(photo: Photo, modifier: Modifier) {
    val cr = LocalContext.current.contentResolver
    val bmp by produceState<Bitmap?>(thumbs.get(photo.id), photo.id) {
        value = thumbs.get(photo.id) ?: withContext(Dispatchers.IO) { thumbnail(cr, photo) }
            ?.also { thumbs.put(photo.id, it) }
    }
    Box(modifier.background(Color(0x22808080))) {
        bmp?.let {
            Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Gallery(
    p: Palette,
    state: GalleryState,
    onPick: (Uri) -> Unit,
    onDelete: (List<Uri>) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(allowed(context)) }
    var reload by remember { mutableStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = allowed(context)
        reload++
    }
    // new photos may have been taken, or the permission changed in Settings
    LifecycleResumeEffect(Unit) {
        granted = allowed(context)
        reload++
        onPauseOrDispose { }
    }
    val photos by produceState<List<Photo>?>(null, granted, reload, state.version) {
        if (granted) {
            value = withContext(Dispatchers.IO) {
                runCatching { queryPhotos(context.contentResolver) }.getOrDefault(emptyList())
            }
        }
    }
    val albums = remember(photos) {
        (photos ?: emptyList()).groupBy { it.album }.values.sortedByDescending { it.size }
    }
    val open = state.album?.let { id -> albums.firstOrNull { it[0].album == id } }
    fun back() {
        if (state.selected.isNotEmpty()) state.selected = emptySet()
        else if (open != null) state.album = null
        else onClose()
    }
    BackHandler { back() }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.selected.isNotEmpty()) "${state.selected.size} selected"
                else open?.get(0)?.albumName ?: "Albums", color = p.ink, fontSize = 26.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 4.dp)
            )
            if (open != null && state.selected.isNotEmpty()) {
                Pill("Delete", p, tint = Color(0xFFD32F2F)) {
                    onDelete(open.filter { it.id in state.selected }.map { it.uri })
                }
                Spacer(Modifier.width(8.dp))
                Pill("Cancel", p) { back() }
            } else {
                Pill("Back", p) { back() }
            }
        }
        val list = photos
        when {
            !granted -> Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Allow access to photos to see your albums.", color = p.inkSoft, textAlign = TextAlign.Center)
                Pill("Allow", p, tint = Color(0xFF0A84FF)) { ask.launch(needed()) }
                Text("If nothing happens, allow Photos for this app in Settings.", color = p.inkSoft, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
            list == null -> Text("Loading…", color = p.inkSoft, modifier = Modifier.padding(16.dp))
            list.isEmpty() -> Text("No pictures found", color = p.inkSoft, modifier = Modifier.padding(16.dp))
            open == null -> LazyVerticalGrid(
                GridCells.Fixed(2),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(albums, key = { it[0].album }) { album ->
                    Column(Modifier.clickable { state.album = album[0].album }) {
                        PhotoThumb(album[0], Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)))
                        Text(album[0].albumName, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${album.size}", color = p.inkSoft, fontSize = 12.sp)
                    }
                }
            }
            else -> LazyVerticalGrid(
                GridCells.Fixed(3),
                state = rememberLazyGridState(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(open, key = { it.id }) { photo ->
                    // long press starts selecting, then a tap adds or removes
                    val chosen = photo.id in state.selected
                    fun toggle() {
                        state.selected = if (photo.id in state.selected) state.selected - photo.id
                        else state.selected + photo.id
                    }
                    Box(
                        Modifier.combinedClickable(
                            onClick = { if (state.selected.isEmpty()) onPick(photo.uri) else toggle() },
                            onLongClick = { toggle() }
                        )
                    ) {
                        PhotoThumb(photo, Modifier.fillMaxWidth().aspectRatio(1f))
                        if (chosen) {
                            Box(Modifier.matchParentSize().background(Color(0x660A84FF)))
                            Text(
                                "✓", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
