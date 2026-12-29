package com.abrah.nightmare

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * ⭐⭐ Where SD 1.5 Swap's ControlNets come from: our own QNN builds, hosted at
 * [REPO] (the user's go-ahead to host them, 2026-09-30), one file per TYPE and
 * chip TIER, installed as `models/_controlnet/<type>.bin` ([SwapInputs.controlnetFile]).
 *
 * ⚠ The tier is the phone's, not a preference: `8gen2` is a Hexagon v73 context
 * (8 Gen 2 and newer — newer chips load older-arch contexts), `8gen1` a v69 one with 8 MB
 * VTCM (8 Gen 1 / 8+ Gen 1 — built 2026-10-09 after an 8 Gen 1 user's `_min` canny failed
 * to load), `min` a v68 one with 2 MB VTCM for the rest below v73 (888). A type with no build for
 * this phone's tier is offered as "not available for this chip" — never a
 * download that fails at load. ⚠⚠ Those three are QAIRT 2.49 contexts: they need fp16
 * on the NPU, which the 8s Gen 4 (SM8735) and 8s Gen 3 (SM8635) lack ([DeviceProbe.NO_FP16_SOCS],
 * GitHub #168): the compiler writes that request (`relaxed_precision_flag=true`) for the chip it compiles FOR
 * (soc 43, the 8 Gen 2), not because the network has an fp16 op. The 8s Gen 4 gets [Entry.noFp16] instead, where the
 * flag is false, made two ways, no load on a real 8s Gen 4 confirmed yet, so its first users prove or refute each: canny and depth are the same 2.49 libs compiled for
 * soc 85 (the 8s Gen 4 itself), openpose is a QAIRT 2.28 build. The 8s Gen 3 has 4 MB of VTCM, under their 8, and gets none.
 * ⚠ The 7s Gen 3, 7+ Gen 3 and 7 Gen 4 lack fp16 too: the same rule, so none unless the phone itself measures 8 MB.
 *
 * Installed = the file is there AND its size is the size of THIS tier's build,
 * so a file from another source (AI Hub's v79-only canny, found on the dev phone)
 * reads as not current and is replaced by a download, not trusted.
 */
object ControlNetCatalog {

    private const val TAG = "ControlNetCatalog"

    const val REPO = "AbrahamPJ/nightmare-sd15-controlnet-qnn"
    private const val BASE = "https://huggingface.co/$REPO/resolve/main"

    /** ⭐ SDXL Swap's ControlNets (backend 023): QAIRT 2.50 contexts per Hexagon arch. */
    const val SDXL_REPO = "AbrahamPJ/nightmare-sdxl-controlnet-qnn"
    private const val SDXL_BASE = "https://huggingface.co/$SDXL_REPO/resolve/main"

    data class Build(val path: String, val bytes: Long)

    /**
     * One TYPE for one family: its builds per tier. A missing tier = not offered on those chips.
     * ⭐ SD 1.5's are by tier ([v73] / [min]); SDXL's by exact arch ([byArch]: 75, 79, 81 — a
     * phone takes the highest at or below its own).
     */
    data class Entry(
        val type: String,
        val label: String,
        val v73: Build?,
        val min: Build?,
        /** ⭐ The v69 / 8 MB tier (8 Gen 1), ahead of [min] on those phones. */
        val v69: Build? = null,
        /** ⭐ The build that asks for no fp16 (v73, 8 MB), for a [DeviceProbe.Caps.noNpuFp16] chip: GitHub #168. */
        val noFp16: Build? = null,
        val family: Family = Family.SD15_SWAP,
        val byArch: Map<Int, Build> = emptyMap(),
        val base: String = BASE,
        /** ⭐ What the file must be, where it comes from somebody else's page. */
        val sha256: String? = null,
        /** ⭐ An id of its own, for a second one of the same family. */
        val named: String? = null,
    ) {
        /** ⭐ The key of its file, its download row and its install — [idFor]. */
        val id: String get() = named ?: idFor(family, type)
    }

    /**
     * ⭐⭐ One ControlNet = one id: SD 1.5's keep their bare type (`canny`, the files and rows
     * that already exist), SDXL's are `sdxl_<type>` — a different network for the same idea.
     */
    fun idFor(family: Family?, type: String): String =
        when (family) {
            Family.SDXL_SWAP -> "sdxl_$type"
            // ⭐ One file for both of Anima's kinds.
            Family.ANIMA_DIT -> AnimaControl.ID
            else -> type
        }

    val ENTRIES = listOfNotNull(
        // ⭐ Our own build (2026-09-30) — AI Hub's canny is v79-only.
        Entry(
            SwapInputs.CANNY, "Canny ControlNet",
            v73 = Build("canny/controlnet_8gen2.bin", 370_987_120L),
            min = Build("canny/controlnet_min.bin", 373_538_888L),
            v69 = Build("canny/controlnet_8gen1.bin", 369_672_304L),
            noFp16 = Build("canny/controlnet_8sgen4.bin", 370_987_080L),
        ),
        Entry(
            SwapInputs.DEPTH, "Depth ControlNet",
            v73 = Build("depth/controlnet_8gen2.bin", 371_146_864L),
            min = Build("depth/controlnet_min.bin", 373_518_408L),
            v69 = Build("depth/controlnet_8gen1.bin", 369_705_072L),
            noFp16 = Build("depth/controlnet_8sgen4.bin", 371_146_824L),
        ),
        Entry(
            SwapInputs.OPENPOSE, "Openpose ControlNet",
            v73 = Build("openpose/controlnet_8gen2.bin", 370_966_640L),
            min = null,
            v69 = Build("openpose/controlnet_8gen1.bin", 369_692_784L),
            noFp16 = Build("openpose/controlnet_8sgen4_q228.bin", 371_431_000L),
        ),
        // ⭐⭐ SDXL (npuforge `docs/SDXL-SWAP-TEMPLATE.md` §7b; hosted 2026-10-07): canny and depth
        // openrail++ as their diffusers sources; openpose is thibaud's, whose card defers to
        // OpenPose's (non-commercial) licence — hosted at the user's call, 2026-10-07.
        Entry(
            SwapInputs.CANNY, "SDXL Canny ControlNet", v73 = null, min = null,
            family = Family.SDXL_SWAP, base = SDXL_BASE,
            byArch = mapOf(
                75 to Build("canny/controlnet_v75.bin", 1_287_945_272L),
                79 to Build("canny/controlnet_v79.bin", 1_286_491_192L),
                81 to Build("canny/controlnet_v81.bin", 1_294_216_248L),
            ),
        ),
        Entry(
            SwapInputs.DEPTH, "SDXL Depth ControlNet", v73 = null, min = null,
            family = Family.SDXL_SWAP, base = SDXL_BASE,
            byArch = mapOf(
                75 to Build("depth/controlnet_v75.bin", 1_288_334_392L),
                79 to Build("depth/controlnet_v79.bin", 1_286_433_848L),
                81 to Build("depth/controlnet_v81.bin", 1_294_036_024L),
            ),
        ),
        Entry(
            SwapInputs.OPENPOSE, "SDXL Openpose ControlNet", v73 = null, min = null,
            family = Family.SDXL_SWAP, base = SDXL_BASE,
            byArch = mapOf(
                75 to Build("openpose/controlnet_v75.bin", 1_287_969_848L),
                79 to Build("openpose/controlnet_v79.bin", 1_286_593_592L),
                81 to Build("openpose/controlnet_v81.bin", 1_294_060_600L),
            ),
        ),
        // ⭐ Anima's ([AnimaControl]): the author's own file, at one revision. ⚠ Non-commercial: left out of some builds.
        Entry(
            SwapInputs.DEPTH, "Anima ControlNet",
            v73 = Build("anima-vace-depth.safetensors", 595_906_144L), min = null, family = Family.ANIMA_DIT,
            base = "https://huggingface.co/TaihoC/Anima-ControlNet-VACE-Depth/resolve/4ffaa3cf5854d5eac5b13447e043d2a8ff2cc4e7",
            sha256 = "29762e7037bd74b70abaa832c79d10159d5e7e0612045961318e304eb50e802d",
        ).takeIf { AnimaControl.inBuild },
        // ⭐ …and Inpaint's two small ones, each its author's file at one revision, made into the engine's on the phone ([AnimaNets]).
        Entry(
            InpaintFix.PARAM, "Anima Inpaint fix",
            v73 = Build("anima-lllite-inpainting-v2.safetensors", 65_772_872L), min = null, family = Family.ANIMA_DIT,
            base = "https://huggingface.co/kohya-ss/Anima-LLLite/resolve/36ba7f2f498a1ca63cc77fc7a1298652f72d4524",
            sha256 = "5242e677d2be34ee70ca7c97c3b14ff5ee49838c03fc1e60ac4852a180db6ef5", named = InpaintFix.ID,
        ).takeIf { AnimaPose.inBuild },
        Entry(
            SwapInputs.OPENPOSE, "Anima Pose",
            v73 = Build("anima_3dpose_outline_7000.safetensors", 51_133_584L), min = null, family = Family.ANIMA_DIT,
            base = "https://huggingface.co/toyxyz/Anima_ControlNet-LLLite/resolve/37f3a4b6574f1dce3dfe3b5440285a39b11b3d8d",
            sha256 = "8e2c90505c4363f74ea2deef427dd3b3f8e91ec41c40ab1955f18040fc15b708", named = AnimaPose.ID,
        ).takeIf { AnimaPose.inBuild },
    )

    /** The entry for [id] ([idFor]). */
    fun entry(id: String): Entry? = ENTRIES.firstOrNull { it.id == id }

    /** This phone's build of [id], or null when there is none for its chip. */
    fun buildFor(id: String, caps: DeviceProbe.Caps = DeviceProbe.caps()): Build? {
        val e = entry(id) ?: return null
        // ⭐ Not a QNN context: it runs where our own engine runs Anima's extras.
        if (e.family == Family.ANIMA_DIT) return e.v73.takeIf { AnimaControl.runsOn(caps) }
        // ⚠ A chip known not to be a Snapdragon (MediaTek, Exynos, Tensor) loads no QNN context and opens no Swap flow.
        if (!caps.qualcomm) return null
        // ⚠ A known chip with no Skel here (an 8 Elite Gen 6) runs no context at all.
        if (caps.known && !caps.staged) return null
        // ⚠⚠ GitHub #168: every other build below asks for fp16, which an 8s Gen 4 / 8s Gen 3
        // ([DeviceProbe.NO_FP16_SOCS], v73 by arch) refuses at load AFTER a 370 MB download. Such a chip gets
        // [Entry.noFp16] (`docs/DEVICES.md` §5) or nothing, never a fallback to those: SDXL has none, and the 8s Gen 3's 4 MB of VTCM
        // is under the 8 MB it asks for. Every row, picker and install derives from this function.
        if (caps.noNpuFp16) return e.noFp16?.takeIf { caps.arch >= 73 && caps.vtcmMb >= 8 }
        if (e.byArch.isNotEmpty()) {
            // ⚠ An UNKNOWN chip is offered the v79 build — the arch most SDXL Swap phones have.
            val arch = if (caps.known) caps.arch else 79
            return e.byArch.filterKeys { it <= arch }.maxByOrNull { it.key }?.value
        }
        // ⚠ An UNKNOWN chip is offered the v73 build (`DeviceProbe.Caps.known`'s rule
        // for flows: an unknown chip is offered everything).
        return when {
            !caps.known || caps.arch >= 73 -> e.v73 ?: e.min
            caps.arch >= 69 && caps.vtcmMb >= 8 -> e.v69 ?: e.min
            else -> e.min
        }
    }

    /**
     * ⭐ The string naming this phone's build of [id] when it is NOT the common one — the 8 Gen 1
     * (v69) or the older-chip (`min`) build — or null. An 8 Gen 1 user read "Canny ControlNet",
     * the same words as before their build existed, and concluded nothing had changed (2026-10-11).
     * The 8s Gen 4's build (GitHub #168) is named for the same reason.
     */
    fun buildLabelRes(id: String, caps: DeviceProbe.Caps = DeviceProbe.caps()): Int? {
        val e = entry(id) ?: return null
        val b = buildFor(id, caps) ?: return null
        return when {
            e.byArch.isNotEmpty() -> null
            b == e.v69 -> R.string.controlnet_build_8gen1
            b == e.noFp16 -> R.string.controlnet_build_8sgen4
            b == e.min && e.v73 != e.min -> R.string.controlnet_build_older
            else -> null
        }
    }

    fun isInstalled(context: Context, type: String): Boolean {
        val b = buildFor(type) ?: return false
        return SwapInputs.controlnetFile(context, type).length() == b.bytes
    }

    fun bytesOnDisk(context: Context, type: String): Long = SwapInputs.controlnetFile(context, type).length() + AnimaNets.extraBytes(context, type)

    /** Fetch this phone's build of [type]. ⚠ Blocking — off the main thread. */
    fun install(
        context: Context,
        type: String,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean = { false },
    ) {
        val b = buildFor(type) ?: throw IOException("no $type ControlNet for this phone's chip yet")
        val target = SwapInputs.controlnetFile(context, type)
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, "${target.name}.part")
        UpscalerCatalog.download("${entry(type)!!.base}/${b.path}", part, b.bytes, onProgress, isCancelled)
        if (part.length() != b.bytes) {
            val got = part.length()
            part.delete()
            throw IOException("${entry(type)?.label}: downloaded $got bytes, expected ${b.bytes}")
        }
        if (!LoraInstall.matches(part, entry(type)?.sha256)) {
            part.delete()
            throw IOException("${entry(type)?.label}: the download is damaged (SHA-256 does not match). Download again.")
        }
        target.delete()
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
        Log.i(TAG, "installed $type (${b.path}, ${b.bytes} bytes)")
        AnimaNets.changed(context, type, onProgress, isCancelled)
    }

    fun delete(context: Context, type: String) {
        SwapInputs.controlnetFile(context, type).delete()
        AnimaNets.changed(context, type)
    }
}
