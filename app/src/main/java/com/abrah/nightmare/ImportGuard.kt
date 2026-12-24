package com.abrah.nightmare

/**
 * ⭐ When a picked file is refused by the LoRA and embedding imports before a byte is copied. Both took any
 * `.safetensors` whole, a checkpoint of gigabytes included, and listed it as a LoRA (review round 2,
 * untrusted-files-4). Pure, so the rule is tested without a picker.
 */
internal object ImportGuard {
    sealed interface Refusal {
        data class TooLarge(val mb: Long) : Refusal
        /** [what] is [CustomModels.ImportKind.NeedsConverting.what]: the Models import refuses it too, so the sentence is its own. */
        data class Checkpoint(val what: String) : Refusal
        /** ⭐ A text encoder ([CustomModels.isTextEncoder]): `clip_l` is 246 MB, under the cap. */
        object TextEncoder : Refusal
    }

    /**
     * [bytes] is the provider's SIZE, -1 or 0 when it does not say (no refusal by size then). The same cap as a
     * CivitAI download ([LoraSources.MAX_LORA_BYTES]). [kind] reads the header ([CustomModels.sniffImport]), null when
     * it cannot; it is asked only when the size passes, so a 6 GB file is refused without a read.
     *
     * ⚠⚠ Only an SD 1.5 or SDXL checkpoint's own tensors ([CustomModels.ImportKind.NeedsConverting]) and a text
     * encoder's refuse by kind (LoRA tensors are looked for first). [CustomModels.kindOfHeader] calls any table it does not know a DiT
     * checkpoint, and a LoRA in a layout it does not know must still import. An SD 1.5 checkpoint in fp16 is
     * 1.99 GiB, under the cap, which is why the header is read at all.
     */
    fun refusal(bytes: Long, kind: () -> CustomModels.ImportKind?): Refusal? {
        if (bytes > LoraSources.MAX_LORA_BYTES) return Refusal.TooLarge(bytes shr 20)
        return when (val k = kind()) {
            is CustomModels.ImportKind.NeedsConverting -> Refusal.Checkpoint(k.what)
            CustomModels.ImportKind.TextEncoder -> Refusal.TextEncoder
            else -> null
        }
    }
}
