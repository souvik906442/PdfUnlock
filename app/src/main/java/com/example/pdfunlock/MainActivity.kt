@file:OptIn(ExperimentalTextApi::class)

package com.example.pdfunlock

import androidx.compose.ui.draw.drawWithContent
import androidx.activity.result.IntentSenderRequest
import android.provider.MediaStore
import android.provider.DocumentsContract
import android.content.pm.PackageManager
import android.content.IntentSender
import android.app.RecoverableSecurityException
import android.Manifest
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.activity.compose.BackHandler
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.OpenableColumns
import android.util.LruCache
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.lifecycleScope
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

// ---- Artefact look: Candy accents, Plus Jakarta Sans, wallpaper + glass-style surfaces ----

internal val Sky = Color(0xFF0A84FF)       // Candy.Sky: the primary action
private val Tomato = Color(0xFFFF5B4F)    // Candy.Tomato: errors
private val SigGreen = Color(0xFF2FBF71)
private val SigAmber = Color(0xFFF5A623)
private val InkLight = Color(0xFF172033)
private val InkDark = Color(0xFFEEF1FF)

internal val Jakarta = FontFamily(
    Font(R.font.jakarta, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.jakarta, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.jakarta, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

private fun type(size: Int, weight: FontWeight) =
    TextStyle(fontFamily = Jakarta, fontSize = size.sp, fontWeight = weight)

private val Headline = type(32, FontWeight.Bold)
private val Title = type(18, FontWeight.Bold)
private val BodyStrong = type(15, FontWeight.SemiBold)
private val Body = type(15, FontWeight.Normal)
private val Caption = type(12, FontWeight.Normal)

internal class Palette(val dark: Boolean) {
    val ink = if (dark) InkDark else InkLight
    val inkSoft = ink.copy(alpha = 0.66f)
    val line = ink.copy(alpha = 0.10f)
    val glass = if (dark) Color(0xFFC9D2FF).copy(alpha = 0.11f) else Color.White.copy(alpha = 0.26f)
    val rim = if (dark) Color.White.copy(alpha = 0.26f) else Color.White.copy(alpha = 0.70f)
    val frost = if (dark) Color(0xFF1A1B3C).copy(alpha = 0.90f) else Color(0xFFF3F6FC).copy(alpha = 0.86f)
    val wall = if (dark) listOf(Color(0xFF0A0B1E), Color(0xFF14123A), Color(0xFF0B1030))
    else listOf(Color(0xFF9AB4DC), Color(0xFFB3C5E8), Color(0xFFA8BEE3))
    val bloomA = if (dark) Color(0xFF1E6FD9).copy(alpha = 0.46f) else Color(0xFFCDF2F3).copy(alpha = 0.62f)
    val bloomB = if (dark) Color(0xFF7C3AED).copy(alpha = 0.52f) else Color(0xFFD9C3F4).copy(alpha = 0.58f)
}

private fun Modifier.wallpaper(p: Palette): Modifier =
    this.background(Brush.verticalGradient(p.wall)).drawBehind {
        drawRect(
            Brush.radialGradient(
                listOf(p.bloomA, Color.Transparent),
                center = Offset(size.width * 0.15f, size.height * 0.10f),
                radius = size.width * 0.9f
            )
        )
        drawRect(
            Brush.radialGradient(
                listOf(p.bloomB, Color.Transparent),
                center = Offset(size.width * 0.90f, size.height * 0.80f),
                radius = size.width * 0.9f
            )
        )
    }

@Composable
private fun Modifier.pressScale(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "press"
    )
    return this.graphicsLayer { scaleX = scale; scaleY = scale }
}

/** Capsule button. With [tint] it is the vivid blue action pill, without it a frosted one. */
@Composable
internal fun Pill(
    text: String,
    p: Palette,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .pressScale(source)
            .clip(shape)
            .background(tint ?: p.glass)
            .border(1.dp, p.rim, shape)
            .clickable(interactionSource = source, indication = null, enabled = enabled) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = if (tint != null) Color.White else p.ink,
            style = BodyStrong,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun Text(
    text: String,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip
) = androidx.compose.material3.Text(
    text = text, color = color, style = style, modifier = modifier,
    textAlign = textAlign, maxLines = maxLines, overflow = overflow
)

// ---- PDF pages (rendered from the unlocked copy) ----

private class PdfPages(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    private val widthPx: Int
) {
    val count: Int = renderer.pageCount
    private val cache = LruCache<Int, Bitmap>(3)
    private var closed = false

    fun render(i: Int): Bitmap? = synchronized(this) {
        if (closed) return@synchronized null
        val hit = cache.get(i)
        if (hit != null) return@synchronized hit
        try {
            renderer.openPage(i).use { page ->
                // 2x the screen width so zoomed-in pages stay sharp; plain width if memory runs short
                fun draw(w: Int): Bitmap {
                    val h = (w.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    b.eraseColor(android.graphics.Color.WHITE)
                    page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return b
                }
                val b = try {
                    draw(widthPx * 2)
                } catch (_: OutOfMemoryError) {
                    cache.evictAll()
                    draw(widthPx)
                }
                cache.put(i, b)
                b
            }
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    fun close() = synchronized(this) {
        closed = true
        try { renderer.close() } catch (_: Exception) {}
        try { pfd.close() } catch (_: Exception) {}
    }
}

private enum class Outcome { OK, WRONG, ERROR }
private enum class Phase { Empty, Loading, Locked, Ready, Failed }

class MainActivity : ComponentActivity() {

    private var sourceUri: Uri? = null
    private var fingerprint: String? = null
    private var lastError: String? = null
    private val unlockedFile by lazy { File(cacheDir, "unlocked.pdf") }

    private var docName by mutableStateOf<String?>(null)
    private var phase by mutableStateOf(Phase.Empty)
    private var pages by mutableStateOf<PdfPages?>(null)
    private var askPassword by mutableStateOf(false)
    private var passwordWrong by mutableStateOf(false)
    private var prefill by mutableStateOf("")
    private var kind by mutableStateOf(Kind.Pdf)
    private var textLines by mutableStateOf<List<String>?>(null)
    private var docBlocks by mutableStateOf<List<DocBlock>?>(null)
    private var sheets by mutableStateOf<List<Office.Sheet>?>(null)
    private var slideCount by mutableStateOf(0)
    private var picture by mutableStateOf<Bitmap?>(null)
    private val pictureView = ImageViewState()
    private var cropping by mutableStateOf(false)
    private var editingPhoto by mutableStateOf(false)
    private var showGallery by mutableStateOf(false)
    // the open picture was picked in the gallery, so Back returns there
    private var fromGallery by mutableStateOf(false)
    private val galleryState = GalleryState()
    private val search = PdfSearchState()
    // files waiting for the delete to be confirmed
    private var pendingDelete: List<Uri> = emptyList()
    private var confirmDelete by mutableStateOf<List<Uri>?>(null)

    // Android's own confirmation screen (media files, Android 10 and newer)
    private val deleteRequest =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
            if (r.resultCode != RESULT_OK) return@registerForActivityResult
            // Android 11+ has already deleted them; Android 10 only granted access, so try again
            if (Build.VERSION.SDK_INT >= 30) afterDelete(pendingDelete) else runDelete(pendingDelete)
        }

    private val writePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) runDelete(pendingDelete) else message = "Storage permission is needed to delete"
        }
    // true after crop or rotate: Save, Share and Convert then use the changed picture
    private var pictureEdited by mutableStateOf(false)
    private var showWallpaper by mutableStateOf(false)
    private var hasSaved by mutableStateOf(false)
    private var message by mutableStateOf<String?>(null)
    private var sigReport by mutableStateOf<SigReport?>(null)
    private var showSig by mutableStateOf(false)

    // 0 = hide the signature stamp, 1 = keep the original stamp (yellow "?"), 2 = green tick stamp (only if verified)
    private var sigMode by mutableStateOf(0)

    // print options (the paper size, copies and page range are chosen in Android's own print screen)
    private var showPrint by mutableStateOf(false)
    private var printPer by mutableStateOf(1)
    private var printScale by mutableStateOf("fit")
    private var printBorder by mutableStateOf(false)
    private var printVertical by mutableStateOf(false)
    private var currentPassword = ""
    private val uiPrefs by lazy { getSharedPreferences("ui_prefs", MODE_PRIVATE) }

    private val openLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) openPdf(uri)
        }

    private val saveLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
            if (uri != null) saveTo(uri)
        }

    private val saveJpegLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
            if (uri != null) savePicture(uri, Bitmap.CompressFormat.JPEG)
        }

    private val savePngLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
            if (uri != null) savePicture(uri, Bitmap.CompressFormat.PNG)
        }

    // After editing, the saved copy is opened here
    private val editLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val u = r.data?.data
            if (r.resultCode == RESULT_OK && u != null) openPdf(u)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        PDFBoxResourceLoader.init(applicationContext)
        sigMode = uiPrefs.getInt("sig_mode", if (uiPrefs.getBoolean("hide_sig_stamp", true)) 0 else 1)
        setContent { Screen() }
        // changing the wallpaper can recreate the screen, so reopen the same file
        val last = savedInstanceState?.getString("open_uri")
        if (last != null) openPdf(Uri.parse(last)) else handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        sourceUri?.let { outState.putString("open_uri", it.toString()) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    // ---------------- UI ----------------

    @Composable
    private fun Screen() {
        val dark = isSystemInDarkTheme()
        val p = remember(dark) { Palette(dark) }
        val density = LocalDensity.current
        val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

        BoxWithConstraints(Modifier.fillMaxSize().wallpaper(p)) {
            val doc = pages
            val pageWidthPx = with(density) { (maxWidth - 24.dp).roundToPx() }

            val contentPad = PaddingValues(top = topInset + 84.dp, bottom = bottomInset + 96.dp)
            if (phase == Phase.Ready) {
                when (kind) {
                    Kind.Pdf -> if (doc != null) {
                        PdfSearchWork(doc, unlockedFile, search)
                        val found = if (search.open) search.matches.getOrNull(search.current) else null
                        ZoomableColumn(doc, contentPad, 10.dp, found) {
                            items(doc.count) { i -> PageView(doc, i) }
                        }
                    }
                    Kind.Text -> TextViewer(textLines ?: emptyList(), p, contentPad) { message = it }
                    Kind.Word, Kind.Slides -> WordViewer(docBlocks ?: emptyList(), contentPad, p.inkSoft)
                    Kind.Sheet -> SheetViewer(sheets ?: emptyList(), p, contentPad) { message = it }
                    Kind.Image -> picture?.let { bmp ->
                        if (cropping) {
                            CropViewer(
                                bmp, p, topInset + 84.dp, bottomInset + 96.dp,
                                onDone = { cropPicture(it) },
                                onCancel = { cropping = false }
                            )
                        } else {
                            ImageViewer(
                                bmp, pictureView, p, bottomInset + 96.dp,
                                onRotate = { rotatePicture() },
                                onCrop = { pictureView.reset(); cropping = true },
                                onEdit = { editingPhoto = true },
                                onSave = if (pictureEdited) ({ askSavePicture() }) else null
                            )
                        }
                    }
                    else -> {}
                }
            }

            if (phase == Phase.Empty || phase == Phase.Loading || phase == Phase.Locked || phase == Phase.Failed) {
                Column(
                    Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    when (phase) {
                        Phase.Loading -> {
                            CircularProgressIndicator(color = Sky)
                            Spacer(Modifier.height(16.dp))
                            Text(if (kind == Kind.Pdf) "Unlocking…" else "Opening…", p.inkSoft, Body)
                        }
                        Phase.Locked -> {
                            Text("This PDF is locked", p.ink, Headline.copy(fontSize = 26.sp), textAlign = TextAlign.Center)
                            Spacer(Modifier.height(18.dp))
                            Pill("Enter password", p, tint = Sky) { passwordWrong = false; askPassword = true }
                        }
                        Phase.Failed -> {
                            Text("Couldn’t open this file", p.ink, Headline.copy(fontSize = 26.sp), textAlign = TextAlign.Center)
                            Spacer(Modifier.height(18.dp))
                            Pill("Open another file", p, tint = Sky) { openLauncher.launch(arrayOf("*/*")) }
                        }
                        else -> {
                            Text("PDF Unlock", p.ink, Headline)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "Unlock a password-protected PDF and save a copy without the password. Pictures, Word, Excel, PowerPoint and text files open too.",
                                p.inkSoft, Body, textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(22.dp))
                            Pill("Open file", p, tint = Sky) { openLauncher.launch(arrayOf("*/*")) }
                            Spacer(Modifier.height(12.dp))
                            Pill("Gallery", p) { showGallery = true }
                        }
                    }
                }
            }

            // while searching, the search controls replace both bars
            val searching = search.open && phase == Phase.Ready && kind == Kind.Pdf
            if (searching) SearchControls(p, search, topInset, 16.dp)

            if (phase != Phase.Empty && !searching) {
                // floating top bar
                Column(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = topInset + 8.dp, start = 12.dp, end = 12.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(p.frost)
                        .border(1.dp, p.rim, RoundedCornerShape(26.dp))
                        .padding(horizontal = 18.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            docName ?: "PDF", p.ink, Title,
                            modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        val rep = sigReport
                        if (rep != null && phase == Phase.Ready && kind == Kind.Pdf) {
                            Spacer(Modifier.width(10.dp))
                            SigBadge(rep.level) { showSig = true }
                        }
                        if (kind == Kind.Pdf && phase == Phase.Ready) {
                            Text(
                                "Search", p.ink, BodyStrong,
                                modifier = Modifier.clickable { search.open = true }.padding(start = 14.dp)
                            )
                        }
                        val current = sourceUri
                        if (current != null && phase != Phase.Loading) {
                            // kept small so the top bar does not grow
                            Text(
                                "Delete", Color(0xFFFF5A52), BodyStrong,
                                modifier = Modifier.clickable { requestDelete(listOf(current)) }.padding(start = 14.dp)
                            )
                        }
                    }
                    val sub = when (phase) {
                        Phase.Ready -> when (kind) {
                            Kind.Pdf -> "Unlocked · ${pages?.count ?: 0} pages"
                            Kind.Text -> "Text · ${textLines?.size ?: 0} lines · tap a line, or Words for exact text"
                            Kind.Word -> "Word document · tap Edit to change the text"
                            Kind.Sheet -> "Excel · ${sheets?.size ?: 0} sheet(s) · tap a cell to copy, long-press for the row · Edit to change values"
                            Kind.Slides -> "PowerPoint · $slideCount slides · text only"
                            Kind.Image -> "Picture · pinch or double-tap to zoom"
                            else -> ""
                        }
                        Phase.Loading -> if (kind == Kind.Pdf) "Unlocking…" else "Opening…"
                        Phase.Locked -> "Locked"
                        else -> "Couldn’t open"
                    }
                    Text(sub, p.inkSoft, Caption)
                }

                // floating bottom bar
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = bottomInset + 10.dp, start = 12.dp, end = 12.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(30.dp))
                        .background(p.frost)
                        .border(1.dp, p.rim, RoundedCornerShape(30.dp))
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Pill("Open", p, Modifier.weight(1f)) { openLauncher.launch(arrayOf("*/*")) }
                    if (hasSaved && kind == Kind.Pdf) {
                        Pill("Forget password", p, Modifier.weight(1.5f)) { forgetPassword() }
                    }
                    if (kind == Kind.Pdf) {
                        Pill(
                            "Save unlocked", p, Modifier.weight(1.5f),
                            tint = Sky, enabled = phase == Phase.Ready
                        ) {
                            saveLauncher.launch((docName ?: "document.pdf").substringBeforeLast('.') + "_unlocked.pdf")
                        }
                    }
                    if (kind == Kind.Pdf) {
                        Pill("Print", p, Modifier.weight(1f), enabled = phase == Phase.Ready) { showPrint = true }
                    }
                    if (kind == Kind.Word || kind == Kind.Sheet) {
                        Pill("Edit", p, Modifier.weight(1f), tint = Sky, enabled = phase == Phase.Ready) { startEdit() }
                    }
                    if (kind == Kind.Image) {
                        Pill("Wallpaper", p, Modifier.weight(1.6f), tint = Sky, enabled = phase == Phase.Ready) {
                            showWallpaper = true
                        }
                    }
                    Pill("Convert", p, Modifier.weight(1.2f), enabled = phase == Phase.Ready) {
                        shareFile("com.example.converter")
                    }
                    Pill("Share", p, Modifier.weight(1f), enabled = phase == Phase.Ready) { shareFile() }
                }
            }

            // short message
            val msg = message
            if (msg != null) {
                LaunchedEffect(msg) { delay(2500); message = null }
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = bottomInset + (if (kind == Kind.Text || kind == Kind.Sheet) 176.dp else 96.dp))
                        .clip(RoundedCornerShape(50))
                        .background(p.frost)
                        .border(1.dp, p.rim, RoundedCornerShape(50))
                        .padding(horizontal = 18.dp, vertical = 11.dp)
                ) { Text(msg, p.ink, BodyStrong) }
            }

            // declared before the gallery and editor, so their own Back handling wins
            BackHandler(enabled = fromGallery && !cropping && !showGallery && !editingPhoto) { showGallery = true }

            BackHandler(enabled = search.open && !showGallery) { search.open = false }

            if (showGallery) {
                // a solid layer that also swallows touches meant for the screen below
                Box(Modifier.fillMaxSize().wallpaper(p).pointerInput(Unit) { detectTapGestures { } }) {
                    Gallery(
                        p, galleryState,
                        onPick = { uri -> openPdf(uri); fromGallery = true },
                        onDelete = { requestDelete(it) },
                        onClose = {
                            showGallery = false
                            fromGallery = false
                        }
                    )
                }
            }

            val editable = picture
            if (editingPhoto && editable != null) {
                Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
                    PhotoEditor(
                        editable,
                        onDone = { result ->
                            editingPhoto = false
                            if (result !== editable && picture === editable) {
                                pictureView.reset()
                                picture = result
                                pictureEdited = true
                            }
                        },
                        onCancel = { editingPhoto = false }
                    )
                }
            }

            confirmDelete?.let { list ->
                val name = if (list.size == 1 && list[0] == sourceUri) docName ?: "this file" else "${list.size} file(s)"
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmDelete = null },
                    title = { androidx.compose.material3.Text("Delete $name?") },
                    text = { androidx.compose.material3.Text("This can’t be undone.") },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = { confirmDelete = null; deleteConfirmed(list) }) {
                            androidx.compose.material3.Text("Delete")
                        }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { confirmDelete = null }) {
                            androidx.compose.material3.Text("Cancel")
                        }
                    }
                )
            }

            if (showWallpaper) {
                WallpaperDialog(p, onPick = { applyWallpaper(it) }) { showWallpaper = false }
            }

            if (askPassword) {
                PasswordDialog(
                    p = p,
                    name = docName ?: "PDF",
                    wrong = passwordWrong,
                    initial = prefill,
                    onCancel = { askPassword = false; phase = Phase.Locked },
                    onUnlock = { pw -> askPassword = false; tryUnlock(pw, fromUser = true) }
                )
            }

            if (showPrint) {
                PrintOptionsDialog(
                    p = p,
                    file = unlockedFile,
                    per = printPer, onPer = { printPer = it },
                    scale = printScale, onScale = { printScale = it },
                    border = printBorder, onBorder = { printBorder = it },
                    vertical = printVertical, onVertical = { printVertical = it },
                    onCancel = { showPrint = false },
                    onPrint = { showPrint = false; startPrint() }
                )
            }

            val rep = sigReport
            if (showSig && rep != null) {
                SigDialog(p, rep, sigMode, { changeSigMode(it) }) { showSig = false }
            }
        }
    }

    @Composable
    private fun PrintOptionsDialog(
        p: Palette,
        file: File,
        per: Int, onPer: (Int) -> Unit,
        scale: String, onScale: (String) -> Unit,
        border: Boolean, onBorder: (Boolean) -> Unit,
        vertical: Boolean, onVertical: (Boolean) -> Unit,
        onCancel: () -> Unit,
        onPrint: () -> Unit
    ) {
        val shape = RoundedCornerShape(30.dp)
        Dialog(
            onDismissRequest = onCancel,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Column(
                Modifier
                    .padding(24.dp)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(p.frost.copy(alpha = 0.97f))
                    .border(1.dp, p.rim, shape)
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp)
            ) {
                Text("Print", p.ink, Title)
                Spacer(Modifier.height(10.dp))
                PrintPreview(p, file, per, scale, border, vertical)
                Spacer(Modifier.height(14.dp))
                Text("Pages per sheet", p.ink, BodyStrong)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (n in listOf(1, 2, 4, 6, 9)) {
                        Pill("$n", p, Modifier.weight(1f), tint = if (per == n) Sky else null) { onPer(n) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Scale", p.ink, BodyStrong)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Fit", p, Modifier.weight(1f), tint = if (scale == "fit") Sky else null) { onScale("fit") }
                    Pill("Shrink", p, Modifier.weight(1.3f), tint = if (scale == "shrink") Sky else null) { onScale("shrink") }
                    Pill("Actual", p, Modifier.weight(1.3f), tint = if (scale == "actual") Sky else null) { onScale("actual") }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("75%", p, Modifier.weight(1f), tint = if (scale == "p75") Sky else null) { onScale("p75") }
                    Pill("50%", p, Modifier.weight(1f), tint = if (scale == "p50") Sky else null) { onScale("p50") }
                }
                val pct = when {
                    scale == "p75" -> 75
                    scale == "p50" -> 50
                    scale.startsWith("c") -> (scale.drop(1).toIntOrNull() ?: 100).coerceIn(1, 100)
                    else -> 100
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Custom: $pct%",
                    if (scale.startsWith("c")) Sky else p.inkSoft,
                    BodyStrong
                )
                androidx.compose.material3.Slider(
                    value = pct.toFloat(),
                    onValueChange = { v -> onScale("c" + v.toInt().coerceIn(1, 100)) },
                    valueRange = 1f..100f,
                    modifier = Modifier.fillMaxWidth(),
                    colors = androidx.compose.material3.SliderDefaults.colors(
                        thumbColor = Sky,
                        activeTrackColor = Sky,
                        inactiveTrackColor = p.line
                    )
                )
                if (per > 1) {
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Pill(
                            if (border) "Borders: on" else "Borders: off", p, Modifier.weight(1f),
                            tint = if (border) Sky else null
                        ) { onBorder(!border) }
                        Pill(
                            if (vertical) "Order: down" else "Order: across", p, Modifier.weight(1f),
                            tint = if (vertical) Sky else null
                        ) { onVertical(!vertical) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Next, Android’s print screen lets you pick the printer, paper size, copies, page range and orientation, or Save as PDF.",
                    p.inkSoft, Caption
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Cancel", p, Modifier.weight(1f)) { onCancel() }
                    Pill("Print", p, Modifier.weight(1.5f), tint = Sky) { onPrint() }
                }
            }
        }
    }

    /** Opens Android's print screen for the unlocked copy (it carries the chosen signature-stamp style). */
    private fun startPrint() {
        val f = unlockedFile
        if (!f.exists()) { message = "Nothing to print yet"; return }
        val (cols, rows) = when (printPer) {
            2 -> 2 to 1
            4 -> 2 to 2
            6 -> 3 to 2
            9 -> 3 to 3
            else -> 1 to 1
        }
        val opts = PrintOpts(cols, rows, printScale, printVertical, printBorder)
        val name = (docName ?: "document").substringBeforeLast('.')
        val adapter = if (opts.direct) FilePrintAdapter(f, name) else SheetPrintAdapter(this, f, name, opts)
        val land = if (opts.perSheet > 1) cols > rows else PrintLayout.firstPageLandscape(f)
        val size = PrintAttributes.MediaSize.ISO_A4.let { if (land) it.asLandscape() else it }
        try {
            val pm = getSystemService(PRINT_SERVICE) as PrintManager
            pm.print(name, adapter, PrintAttributes.Builder().setMediaSize(size).build())
        } catch (e: Exception) {
            message = "Print failed: ${e.message}"
        }
    }

    @Composable
    private fun SigBadge(level: SigLevel, onClick: () -> Unit) {
        val (color, label) = when (level) {
            SigLevel.VALID -> SigGreen to "✓ Verified"
            SigLevel.WARN -> SigAmber to "! Check"
            SigLevel.BAD -> Tomato to "✕ Altered"
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(color)
                .clickable { onClick() }
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(label, Color.White, Caption.copy(fontWeight = FontWeight.Bold), maxLines = 1)
        }
    }

    @Composable
    private fun SigDialog(
        p: Palette,
        rep: SigReport,
        mode: Int,
        onMode: (Int) -> Unit,
        onClose: () -> Unit
    ) {
        val shape = RoundedCornerShape(30.dp)
        val fmt = remember { java.text.SimpleDateFormat("dd MMM yyyy, HH:mm", java.util.Locale.getDefault()) }
        Dialog(
            onDismissRequest = onClose,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Column(
                Modifier
                    .padding(24.dp)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(p.frost.copy(alpha = 0.97f))
                    .border(1.dp, p.rim, shape)
                    .padding(22.dp)
            ) {
                val (head, headColor) = when (rep.level) {
                    SigLevel.VALID -> "Signature verified" to SigGreen
                    SigLevel.WARN -> "Signature found — not fully trusted" to SigAmber
                    SigLevel.BAD -> "Signature is broken or file was altered" to Tomato
                }
                Text("Digital signature", p.ink, Title)
                Spacer(Modifier.height(4.dp))
                Text(head, headColor, BodyStrong)
                Spacer(Modifier.height(14.dp))

                Column(
                    Modifier
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    rep.entries.forEachIndexed { i, e ->
                        if (i > 0) Spacer(Modifier.height(16.dp))
                        Text(e.signer, p.ink, BodyStrong)
                        if (e.issuer.isNotEmpty()) Text("Issued by ${e.issuer}", p.inkSoft, Caption)
                        e.signedAt?.let { Text("Signed ${fmt.format(it)}", p.inkSoft, Caption) }
                        if (!e.reason.isNullOrBlank()) Text("Reason: ${e.reason}", p.inkSoft, Caption)
                        if (!e.location.isNullOrBlank()) Text("Location: ${e.location}", p.inkSoft, Caption)
                        Spacer(Modifier.height(8.dp))
                        e.checks.forEach { c ->
                            val (mark, col) = when (c.state) {
                                CheckState.OK -> "✓" to SigGreen
                                CheckState.WARN -> "!" to SigAmber
                                CheckState.BAD -> "✕" to Tomato
                                CheckState.INFO -> "•" to p.inkSoft
                            }
                            Row(Modifier.padding(vertical = 3.dp)) {
                                Text(mark, col, BodyStrong, modifier = Modifier.width(22.dp))
                                Text(c.text, p.ink, Body, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "This check runs on the original file. A copy saved with “Save unlocked” is re-written, so it will not carry the signature.",
                        p.inkSoft, Caption
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text("Signature stamp on the page", p.ink, BodyStrong)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Hide", p, Modifier.weight(1f), tint = if (mode == 0) Sky else null) { onMode(0) }
                    Pill("Original", p, Modifier.weight(1.3f), tint = if (mode == 1) Sky else null) { onMode(1) }
                    Pill("Green ✓", p, Modifier.weight(1.3f), tint = if (mode == 2) Sky else null) { onMode(2) }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Hide: no stamp. Original: the yellow “?” stamp. Green ✓: a tick stamp drawn by PdfUnlock, only when its check above is green. Also applies to the saved and shared copy.",
                    p.inkSoft, Caption
                )
                Spacer(Modifier.height(18.dp))
                Pill("Close", p, Modifier.fillMaxWidth(), tint = Sky) { onClose() }
            }
        }
    }

    @Composable
    private fun PageView(doc: PdfPages, index: Int) {
        val bmp by produceState<Bitmap?>(null, doc, index) {
            value = withContext(Dispatchers.Default) { doc.render(index) }
        }
        Box(
            Modifier
                .padding(horizontal = 12.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White)
                .drawWithContent {
                    drawContent()
                    if (search.open) {
                        search.matches.forEachIndexed { n, match ->
                            if (match.page == index) {
                                val shade = if (n == search.current) Color(0x99FF8F00) else Color(0x66FFEB3B)
                                for (box in match.boxes) {
                                    drawRect(
                                        shade,
                                        Offset(box.l * size.width, box.t * size.height),
                                        androidx.compose.ui.geometry.Size((box.r - box.l) * size.width, (box.b - box.t) * size.height)
                                    )
                                }
                            }
                        }
                    }
                }
                .then(if (bmp == null) Modifier.aspectRatio(0.707f) else Modifier)
        ) {
            bmp?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth(),
                    contentScale = ContentScale.FillWidth
                )
            }
        }
    }

    @Composable
    private fun PasswordDialog(
        p: Palette,
        name: String,
        wrong: Boolean,
        initial: String,
        onCancel: () -> Unit,
        onUnlock: (String) -> Unit
    ) {
        var pw by remember { mutableStateOf(initial) }
        var show by remember { mutableStateOf(false) }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        val shape = RoundedCornerShape(30.dp)

        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
        ) {
            Column(
                Modifier
                    .padding(24.dp)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(p.frost.copy(alpha = 0.97f))
                    .border(1.dp, p.rim, shape)
                    .padding(22.dp)
            ) {
                Text("Enter password", p.ink, Title)
                Spacer(Modifier.height(4.dp))
                Text(name, p.inkSoft, Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(16.dp))

                val fieldShape = RoundedCornerShape(18.dp)
                BasicTextField(
                    value = pw,
                    onValueChange = { pw = it },
                    singleLine = true,
                    textStyle = Body.copy(color = p.ink),
                    cursorBrush = SolidColor(Sky),
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onUnlock(pw) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    decorationBox = { inner ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(fieldShape)
                                .background(p.ink.copy(alpha = 0.07f))
                                .border(1.dp, if (wrong) Tomato else p.line, fieldShape)
                                .padding(start = 16.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.weight(1f).padding(vertical = 15.dp)) {
                                if (pw.isEmpty()) Text("Password", p.inkSoft, Body)
                                inner()
                            }
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { show = !show }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) { Text(if (show) "Hide" else "Show", Sky, BodyStrong) }
                        }
                    }
                )
                if (wrong) {
                    Spacer(Modifier.height(8.dp))
                    Text("The password is incorrect.", Tomato, Caption)
                }
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pill("Cancel", p, Modifier.weight(1f)) { onCancel() }
                    Pill("Unlock", p, Modifier.weight(1f), tint = Sky) { onUnlock(pw) }
                }
            }
        }
    }

    // ---------------- Logic ----------------

    private fun handleIntent(intent: Intent?) {
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND ->
                if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        if (uri != null) openPdf(uri)
    }

    private fun openPdf(uri: Uri) {
        search.reset()
        sourceUri = uri
        docName = queryName(uri) ?: "document.pdf"
        pages?.close()
        pages = null
        sigReport = null
        showSig = false
        askPassword = false
        phase = Phase.Loading
        kind = detectKind(contentResolver, uri, docName)
        textLines = null
        docBlocks = null
        sheets = null
        slideCount = 0
        picture = null
        showWallpaper = false
        pictureView.reset()
        cropping = false
        pictureEdited = false
        editingPhoto = false
        showGallery = false
        fromGallery = false
        if (kind == Kind.Unsupported) {
            hasSaved = false
            phase = Phase.Failed
            message = "This file type isn’t supported yet"
            return
        }
        if (kind != Kind.Pdf) {
            hasSaved = false
            openOther(uri)
            return
        }
        lifecycleScope.launch {
            val fp = withContext(Dispatchers.IO) { fingerprintOf(uri) }
            fingerprint = fp
            val saved = fp?.let { PasswordStore.get(this@MainActivity, it) }
            hasSaved = saved != null || PasswordStore.getLast(this@MainActivity) != null
            // Saved password is tried automatically; otherwise an empty one (unprotected PDFs)
            tryUnlock(saved ?: "", fromUser = false)
        }
    }

    /** Text and Word files: no password step, just read and show. */
    private fun openOther(uri: Uri) {
        val k = kind
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)!!.use { input ->
                        when (k) {
                            Kind.Image -> picture = loadImage(contentResolver, uri)
                            Kind.Text -> textLines = readTextLines(input)
                            Kind.Sheet -> sheets = Office.readSheets(input)
                            Kind.Slides -> {
                                val sl = Office.readSlides(input)
                                slideCount = sl.size
                                docBlocks = slidesToBlocks(sl)
                            }
                            else -> {
                                val bytes = Office.readAll(input)
                                docBlocks = if (Office.isOleBytes(bytes)) {
                                    Office.readDoc(bytes).map { line ->
                                        DocPara(if (line.isEmpty()) emptyList() else listOf(DocRun(line)), 0, false)
                                    }
                                } else {
                                    parseDocx(java.io.ByteArrayInputStream(bytes))
                                }
                            }
                        }
                        Unit
                    }
                }
            }
            if (result.isSuccess) {
                phase = Phase.Ready
            } else {
                phase = Phase.Failed
                message = "Error: ${result.exceptionOrNull()?.message ?: "unknown"}"
            }
        }
    }

    private fun tryUnlock(password: String, fromUser: Boolean) {
        val uri = sourceUri ?: return
        phase = Phase.Loading
        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                try {
                    // nothing to unlock or remove: a plain copy is enough and takes a moment
                    val plain = contentResolver.openInputStream(uri)!!.use { input ->
                        unlockedFile.outputStream().use { copyAndCheckPlain(input, it) }
                    }
                    if (plain) return@withContext Outcome.OK
                    val mode = sigMode
                    // green tick stamp needs PdfUnlock's own check of the ORIGINAL file
                    val okEntry: SigEntry? = if (mode == 2) {
                        runCatching {
                            val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                            SigVerify.verify(this@MainActivity, bytes, password)
                        }.getOrNull()?.takeIf { it.level == SigLevel.VALID }?.entries?.firstOrNull()
                    } else null
                    contentResolver.openInputStream(uri)!!.use { input ->
                        PDDocument.load(input, password).use { doc ->
                            doc.setAllSecurityToBeRemoved(true)
                            if (mode != 1) {
                                val boxes = if (mode == 2 && okEntry != null) SigMark.findBoxes(doc) else emptyList()
                                SigMark.removeStamp(doc)
                                if (okEntry != null && boxes.isNotEmpty()) SigMark.drawChecked(doc, boxes, okEntry)
                            }
                            doc.save(unlockedFile)
                        }
                    }
                    Outcome.OK
                } catch (e: InvalidPasswordException) {
                    Outcome.WRONG
                } catch (e: Exception) {
                    lastError = e.message
                    Outcome.ERROR
                }
            }
            when (outcome) {
                Outcome.OK -> {
                    currentPassword = password
                    if (fromUser && password.isNotEmpty()) {
                        fingerprint?.let { PasswordStore.save(this@MainActivity, it, password) }
                        PasswordStore.saveLast(this@MainActivity, password)
                        hasSaved = true
                    }
                    showPages()
                    verifySignatures(uri, password)
                }
                Outcome.WRONG -> {
                    if (!fromUser) {
                        // this PDF's saved password no longer works
                        fingerprint?.let { PasswordStore.forget(this@MainActivity, it) }
                    }
                    val last = PasswordStore.getLast(this@MainActivity)
                    hasSaved = last != null
                    // First ask: pre-fill the password used for the previous PDF
                    prefill = if (fromUser) "" else (last ?: "")
                    phase = Phase.Locked
                    passwordWrong = fromUser
                    askPassword = true
                }
                Outcome.ERROR -> {
                    phase = Phase.Failed
                    message = "Error: ${lastError ?: "unknown"}"
                }
            }
        }
    }

    /** Checks the digital signature(s) on the ORIGINAL file (the unlocked copy is re-written and loses them). */
    private fun verifySignatures(uri: Uri, password: String) {
        lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    SigVerify.verify(this@MainActivity, bytes, password)
                }.getOrNull()
            }
            if (sourceUri == uri) sigReport = report
        }
    }

    /** Chooses the stamp style (0 hide, 1 original, 2 green tick). Re-creates the unlocked copy with the new choice. */
    private fun changeSigMode(mode: Int) {
        if (mode == sigMode) return
        sigMode = mode
        uiPrefs.edit().putInt("sig_mode", mode).apply()
        if (kind != Kind.Pdf || sourceUri == null) return
        showSig = false
        pages?.close()
        pages = null
        message = when (mode) {
            0 -> "Signature stamp hidden"
            1 -> "Original signature stamp shown"
            else -> "Green tick stamp"
        }
        tryUnlock(currentPassword, fromUser = false)
    }

    private fun rotatePicture() {
        val old = picture ?: return
        lifecycleScope.launch {
            val turned = withContext(Dispatchers.Default) { runCatching { rotate90(old) }.getOrNull() }
            if (turned != null && picture === old) {
                pictureView.reset()
                picture = turned
                pictureEdited = true
            }
        }
    }

    private fun cropPicture(box: CropBox) {
        cropping = false
        val old = picture ?: return
        if (box == CropBox()) return
        lifecycleScope.launch {
            val cut = withContext(Dispatchers.Default) { runCatching { crop(old, box) }.getOrNull() }
            if (cut == null) {
                message = "Couldn’t crop this picture"
            } else if (picture === old) {
                pictureView.reset()
                picture = cut
                pictureEdited = true
            }
        }
    }

    /** PNG, WebP and GIF are saved as PNG to keep transparency, everything else as JPEG. */
    private fun savesAsPng(): Boolean =
        docName?.substringAfterLast('.', "")?.lowercase() in setOf("png", "webp", "gif")

    private fun editedName(): String =
        (docName ?: "picture").substringBeforeLast('.') + "_edited." + if (savesAsPng()) "png" else "jpg"

    private fun askSavePicture() {
        if (savesAsPng()) savePngLauncher.launch(editedName())
        else saveJpegLauncher.launch(editedName())
    }

    private fun savePicture(uri: Uri, format: Bitmap.CompressFormat) {
        val bmp = picture ?: return
        lifecycleScope.launch {
            message = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openOutputStream(uri)!!.use { out ->
                        check(bmp.compress(format, 95, out))
                    }
                    "Saved"
                } catch (e: Exception) {
                    "Save failed: ${e.message}"
                }
            }
        }
    }

    private fun applyWallpaper(which: Int) {
        showWallpaper = false
        val bmp = picture ?: return
        message = "Setting wallpaper…"
        lifecycleScope.launch {
            message = withContext(Dispatchers.IO) {
                putWallpaper(applicationContext, bmp, pictureView, which)
            }
        }
    }

    /** Deletes real files, always after a confirmation. */
    private fun requestDelete(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val media = uris.all { it.authority == MediaStore.AUTHORITY }
        if (media && Build.VERSION.SDK_INT >= 30) {
            pendingDelete = uris
            try {
                val ask = MediaStore.createDeleteRequest(contentResolver, uris)
                deleteRequest.launch(IntentSenderRequest.Builder(ask.intentSender).build())
            } catch (e: Exception) {
                message = "Delete failed: ${e.message}"
            }
        } else if (media || uris.all { DocumentsContract.isDocumentUri(this, it) }) {
            confirmDelete = uris
        } else {
            message = "Shared by another app, delete it from there"
        }
    }

    private fun deleteConfirmed(uris: List<Uri>) {
        pendingDelete = uris
        if (Build.VERSION.SDK_INT < 29 && uris.all { it.authority == MediaStore.AUTHORITY } &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            writePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            runDelete(uris)
        }
    }

    private fun runDelete(uris: List<Uri>) {
        lifecycleScope.launch {
            val done = ArrayList<Uri>()
            var ask: IntentSender? = null
            var error: String? = null
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    try {
                        val ok = if (DocumentsContract.isDocumentUri(this@MainActivity, uri)) {
                            DocumentsContract.deleteDocument(contentResolver, uri)
                        } else {
                            contentResolver.delete(uri, null, null) > 0
                        }
                        if (ok) done.add(uri) else error = "Couldn’t delete"
                    } catch (e: Exception) {
                        if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException) {
                            ask = e.userAction.actionIntent.intentSender
                            break
                        }
                        error = "This file can’t be deleted from here"
                    }
                }
            }
            if (done.isNotEmpty()) afterDelete(done)
            error?.let { message = it }
            ask?.let {
                pendingDelete = uris - done.toSet()
                deleteRequest.launch(IntentSenderRequest.Builder(it).build())
            }
        }
    }

    private fun afterDelete(uris: List<Uri>) {
        message = "Deleted"
        galleryState.selected = emptySet()
        galleryState.version++
        if (sourceUri in uris) {
            val back = fromGallery
            closeFile()
            showGallery = back || showGallery
        }
    }

    private fun closeFile() {
        search.reset()
        sourceUri = null
        docName = null
        pages?.close()
        pages = null
        unlockedFile.delete()
        picture = null
        textLines = null
        docBlocks = null
        sheets = null
        sigReport = null
        showSig = false
        cropping = false
        editingPhoto = false
        pictureEdited = false
        fromGallery = false
        hasSaved = false
        kind = Kind.Pdf
        phase = Phase.Empty
    }

    private fun showPages() {
        try {
            val p = ParcelFileDescriptor.open(unlockedFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val r = PdfRenderer(p)
            pages = PdfPages(p, r, resources.displayMetrics.widthPixels)
            phase = Phase.Ready
        } catch (e: Exception) {
            phase = Phase.Failed
            message = "Error: ${e.message}"
        }
    }

    private fun forgetPassword() {
        fingerprint?.let { PasswordStore.forget(this, it) }
        PasswordStore.forgetLast(this)
        hasSaved = false
        message = "Saved passwords removed"
    }

    /** Opens the editor for .docx / .xlsx. The file is copied to cache first, so any source (Drive, Downloads...) works. */
    private fun startEdit() {
        val uri = sourceUri ?: return
        val name = docName ?: return
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext != "docx" && ext != "xlsx") {
            message = "Only .docx and .xlsx files can be edited"
            return
        }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(cacheDir, "edit_src.$ext")
                    contentResolver.openInputStream(uri)!!.use { input ->
                        f.outputStream().use { input.copyTo(it) }
                    }
                    f
                }
            }
            result.onSuccess { f ->
                editLauncher.launch(
                    Intent(this@MainActivity, EditActivity::class.java)
                        .putExtra("path", f.absolutePath)
                        .putExtra("name", name)
                )
            }.onFailure { message = "Couldn’t open for editing: ${it.message}" }
        }
    }

    /** Sends the open file (the unlocked copy for a PDF) to any app: WhatsApp, Gmail, Drive, Bluetooth... */
    private fun shareFile(targetPackage: String? = null) {
        val edited = if (kind == Kind.Image && pictureEdited) picture else null
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(cacheDir, "share").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    val base = docName ?: "document"
                    val outName =
                        if (kind == Kind.Pdf) base.substringBeforeLast('.') + "_unlocked.pdf"
                        else if (edited != null) editedName() else base
                    val f = File(dir, outName.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
                    if (kind == Kind.Pdf) {
                        unlockedFile.copyTo(f, overwrite = true)
                    } else if (edited != null) {
                        val format = if (savesAsPng()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                        f.outputStream().use { check(edited.compress(format, 95, it)) }
                    } else {
                        contentResolver.openInputStream(sourceUri!!)!!.use { input ->
                            f.outputStream().use { input.copyTo(it) }
                        }
                    }
                    f
                }
            }
            result.onSuccess { f ->
                val ext = f.name.substringAfterLast('.', "").lowercase()
                val mime = if (kind == Kind.Pdf) "application/pdf"
                else MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
                // Converter only declares pdf/docx/xlsx/images/octet-stream, so anything else goes as octet-stream
                val sendMime = if (targetPackage != null &&
                    !(mime == "application/pdf" || mime.startsWith("image/") || ext == "docx" || ext == "xlsx")
                ) "application/octet-stream" else mime
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", f)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = sendMime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (targetPackage != null) setPackage(targetPackage)
                }
                try {
                    if (targetPackage != null) startActivity(send)
                    else startActivity(Intent.createChooser(send, "Share"))
                } catch (e: Exception) {
                    message = if (targetPackage != null) "Converter app is not installed" else "No app to share with"
                }
            }.onFailure { message = "Share failed: ${it.message}" }
        }
    }

    private fun saveTo(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = try {
                contentResolver.openOutputStream(uri)!!.use { out ->
                    unlockedFile.inputStream().use { it.copyTo(out) }
                }
                "Saved"
            } catch (e: Exception) {
                "Save failed: ${e.message}"
            }
            withContext(Dispatchers.Main) { message = result }
        }
    }

    private fun queryName(uri: Uri): String? = try {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && i >= 0) c.getString(i) else null
        }
    } catch (_: Exception) { null }

    private fun querySize(uri: Uri): Long = try {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.SIZE)
            if (c.moveToFirst() && i >= 0) c.getLong(i) else 0L
        } ?: 0L
    } catch (_: Exception) { 0L }

    /** Stable id for the same PDF file: SHA-256 of first 64 KB + file size. */
    private fun fingerprintOf(uri: Uri): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        contentResolver.openInputStream(uri)?.use { s ->
            val buf = ByteArray(65536)
            var read = 0
            while (read < buf.size) {
                val n = s.read(buf, read, buf.size - read)
                if (n < 0) break
                read += n
            }
            md.update(buf, 0, read)
        }
        md.update(querySize(uri).toString().toByteArray())
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) { null }

    override fun onDestroy() {
        pages?.close()
        unlockedFile.delete()
        File(cacheDir, "share").listFiles()?.forEach { it.delete() }
        cacheDir.listFiles()?.forEach { if (it.name.startsWith("edit_src")) it.delete() }
        super.onDestroy()
    }
}
