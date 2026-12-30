package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.MainView
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.ui.DefaultZoom
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.PanelCard
import com.abrah.nightmare.ui.Zoomed
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⚠ Pictures to choose from, NOT the app: two columns upright and a Run as wide as the bar. Built from the app's own parts as they are. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xhdpi")
class LayoutChoicesTest {
    private val moss = ModelCatalog.byId("moss_image_4step")!!
    private val made = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
        android.graphics.Canvas(this).drawPaint(android.graphics.Paint().apply {
            shader = android.graphics.LinearGradient(0f, 0f, 512f, 512f, 0xFF2B5876.toInt(), 0xFFE0A458.toInt(), android.graphics.Shader.TileMode.CLAMP)
        })
    }.asImageBitmap()

    private fun screen(name: String, bar: @Composable () -> Unit, page: @Composable () -> Unit) = drawGolden(filePath = goldenPath(this, name)) {
        NightmareTheme(darkTheme = true) {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                TopBar({}, {}, {}, "MOSS-Image Turbo, 8 steps", MainView.NODES, {}, onZoom = {})
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 8.dp)) { page() }
                bar()
            }
        }
    }

    @Composable
    private fun NodeOf(n: Node, w: Workflow) = NodeInspectorBody(
        nodeId = n.id, node = n, type = NODE_TYPES[n.type], onSetParam = { _, _, _ -> }, onDelete = {}, nodeActions = false, gutter = 8.dp, scrolls = false,
        prefixModel = prefixModelFor(w.graph, n.id),
        preview = made.takeIf { n.type == "core.output" || n.type == "core.image" },
        cropSource = made.takeIf { n.inputs["image"] != null && n.type != "core.output" },
        maskSource = made.takeIf { n.type in com.abrah.nightmare.INPAINT_TYPES },
    )

    private fun columns(name: String, w: Workflow) = screen(name, { TestBar(listOf(SeedState(null, nodeId = "a")), RunCards(moss, "NPU INT8")) }) {
        val c = nodeColumns(w, NODE_TYPES)
        Zoomed(DefaultZoom.SMALL) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (side in listOf(c.inputs, c.makers)) PanelCard(Modifier.weight(1f)) {
                        Column(Modifier.padding(top = 8.dp)) { side.forEach { NodeOf(it, w) } }
                    }
                }
                CompositionLocalProvider(LocalPictureCap provides 260.dp) {
                    PanelCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(top = 8.dp)) { c.results.forEach { NodeOf(it, w) } } }
                }
            }
        }
    }

    @Test fun twoColumnsTextToImage() = columns("choice-two-columns-text", defaultWorkflow())

    @Test fun twoColumnsInpaint() = columns("choice-two-columns-inpaint", inpaintWorkflow())

    /** The seed's line over a Run as wide as the bar. */
    @Test
    fun runAsWideAsTheBar() = screen("choice-run-wide", {
        Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SeedChipRow(listOf(SeedState(null, nodeId = "a")), {}, emptyList(), {}, modifier = Modifier.weight(1f))
                    RunBarCards(RunCards(moss, "NPU INT8"))
                }
                RunButton(busy = false, onRun = {}, onCancelRun = null, modifier = Modifier.fillMaxWidth())
            }
        }
    }) {
        val w = defaultWorkflow()
        PanelCard(Modifier.fillMaxSize()) { Column(Modifier.padding(top = 8.dp)) { w.graph.nodes.forEach { NodeOf(it, w) } } }
    }
}
