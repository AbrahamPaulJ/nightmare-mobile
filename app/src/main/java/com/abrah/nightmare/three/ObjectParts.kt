package com.abrah.nightmare.three

import android.graphics.Bitmap
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.ViewerPills
import com.abrah.nightmare.canvas.ViewerRoom
import com.abrah.nightmare.canvas.viewerSideways
import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.MetaPill
import com.abrah.nightmare.ui.metaValueStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** ⭐ A 3D object in a full screen viewer, both of them: a finger turns it, two zoom and move, a tap closes as on a picture. */
@Composable
internal fun ObjectPage(path: String, still: ImageBitmap?, room: ViewerRoom, onTap: () -> Unit) {
    val tapped by rememberUpdatedState(onTap)
    val said = stringResource(R.string.cd_object)
    Box(
        Modifier.fillMaxSize().testTag("object-page")
            .semantics { contentDescription = said; onClick { tapped(); true } }
            .pointerInput(path) { detectTapGestures(onTap = { tapped() }) },
    ) {
        ObjectView(
            File(path), Modifier.fillMaxSize().padding(start = room.start, end = room.end, top = room.top, bottom = room.bottom),
            still = remember(still) { still?.asAndroidBitmap() }, fullScreen = true,
        )
    }
}

/** ⭐ …on its Output's page: a sideways drag turns it, up and down scroll the page, a tap opens it full screen. */
@Composable
internal fun ObjectOnPage(path: String, still: ImageBitmap, box: Modifier, onOpen: () -> Unit) {
    val open by rememberUpdatedState(onOpen)
    val said = stringResource(R.string.cd_object)
    Box(box.fillMaxWidth(), contentAlignment = Alignment.Center) {
        ObjectView(
            File(path),
            Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true).testTag("object-on-page")
                .semantics { contentDescription = said; onClick { open(); true } }
                .pointerInput(path) { detectTapGestures(onTap = { open() }) },
            still = remember(still) { still.asAndroidBitmap() },
        )
    }
}

/** ⭐ "139K triangles", where a clip says its length. [known] when it is stored; else the file is read once, on IO. */
@Composable
internal fun TrianglesPill(path: String, known: Int? = null, tint: Color? = null) {
    // ⚠ Fresh for each object, as [com.abrah.nightmare.canvas.LengthPill].
    val count = remember(path, known) { mutableStateOf(known) }
    LaunchedEffect(path, known) {
        if (count.value == null) count.value = withContext(Dispatchers.IO) { glbFacts(File(path))?.triangles }
    }
    val n = count.value ?: return
    MetaPill(onPicture = tint != null) {
        Text(stringResource(R.string.object_triangles, trianglesShort(n)), Modifier.padding(end = 8.dp), style = metaValueStyle())
    }
}

/**
 * ⭐ The full screen line "1 / 2" with an arrow on each side, and a swipe on it: a drag on a 3D object turns the object, not the page
 * (the drawing of 2026-12-31). [onTurn] takes -1 or 1.
 * ⚠ The words give way, never an arrow: a long batch label or a large font left the next arrow no width, and nothing else turns the page here.
 * Sideways the column holds the two arrows and little more, so the words stand under them.
 */
@Composable
internal fun PagesLine(at: Int, count: Int, onTurn: (Int) -> Unit, words: @Composable () -> Unit) {
    val turn by rememberUpdatedState(onTurn)
    val swipe = Modifier.testTag("object-pages").pointerInput(Unit) {
        var gone = 0f
        detectHorizontalDragGestures(
            onDragStart = { gone = 0f },
            onDragEnd = { if (gone > viewConfiguration.touchSlop) turn(-1) else if (gone < -viewConfiguration.touchSlop) turn(1) },
        ) { change, by -> change.consume(); gone += by }
    }
    val back: @Composable () -> Unit = {
        HintIconButton(onClick = { onTurn(-1) }, hint = stringResource(R.string.cd_result_back), enabled = at > 0) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = Color.White.copy(alpha = if (at > 0) 1f else 0.38f))
        }
    }
    val forward: @Composable () -> Unit = {
        HintIconButton(onClick = { onTurn(1) }, hint = stringResource(R.string.cd_result_forward), enabled = at < count - 1) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Color.White.copy(alpha = if (at < count - 1) 1f else 0.38f))
        }
    }
    if (viewerSideways()) Column(swipe) { Row { back(); forward() }; words() }
    // ⚠ Above the corner of Back and the eye once it is too wide to stand beside it, as the pills.
    else ViewerPills(above = 36.dp, tag = "object-pages-line") {
        Row(swipe, verticalAlignment = Alignment.CenterVertically) { back(); Box(Modifier.weight(1f, fill = false)) { words() }; forward() }
    }
}
