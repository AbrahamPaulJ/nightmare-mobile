package nightmare;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The prebuilt libraries an APK carries must be the ones the app's code pins. They are gitignored, so each checkout has its
 * own copy and a new pin does not move them.
 *
 * Why: on 2026-12-19 an APK was built with the new DiT engine's pin and the previous engine's Hexagon libraries. Nothing
 * warned; on the phone every DiT model died one second after its launch. The same mix-up shipped twice before (2026-09-20
 * as pure noise, 2026-09-28 as an abort).
 *
 * Plain Java with no Gradle type in it: `app/build.gradle.kts` calls it before a dev or release build, and the app's unit
 * tests compile the same file (`StagedLibsTest`).
 */
public final class StagedLibs {
    private StagedLibs() {}

    private static final Pattern DIT_PIN = Pattern.compile("\"(libggml-htp-v\\d+\\.so)\" to\\s+\"([0-9a-f]{64})\"");
    private static final Pattern MUSIC_PIN = Pattern.compile("Triple\\((\\w+|\"[\\w.-]+\"), [\\d_]+L, \"([0-9a-f]{64})\"\\)");
    private static final Pattern MUSIC_LIB = Pattern.compile("lib(ace|yue|flash)_.*\\.so");

    /** `DitEngine.SKELS`: file name in assets/ditlibs to sha256. */
    public static Map<String, String> ditPins(String ditEngineKt) {
        Map<String, String> pins = new LinkedHashMap<>();
        Matcher m = DIT_PIN.matcher(ditEngineKt);
        while (m.find()) pins.put(m.group(1), m.group(2));
        return pins;
    }

    /** `MusicEngine.FILES` and `FLASH_FILES`: file name in jniLibs (as `jniName` and `flashJniName` make it) to sha256.
     * ⚠ Not `V82_FILES`: the same two names built for older cores, only ever a download. Read too, they took the place of the real pins; bundled, they are refused as wrong files. */
    public static Map<String, String> musicPins(String source) {
        String musicEngineKt = source.replaceFirst("(?s)val V82_FILES\\b.*?\\n    \\)", "");
        Map<String, String> pins = new LinkedHashMap<>();
        int flash = musicEngineKt.indexOf("val FLASH_FILES");
        Matcher m = MUSIC_PIN.matcher(musicEngineKt);
        while (m.find()) pins.put(musicName(m.group(1), flash >= 0 && m.start() > flash), m.group(2));
        return pins;
    }

    private static String musicName(String token, boolean flash) {
        switch (token) {
            case "MAIN": return "libace_synth.so";
            case "LM": return "libace_lm.so";
            case "YUE": return "libyue_synth.so";
            case "TRANSCRIBE": return "libyue_transcribe.so";
            case "FLASH": return "libflash_cli.so";
            default:
                String n = token.replace("\"", "");
                return (flash ? "libflash_" : "libace_") + (n.startsWith("lib") ? n.substring(3) : n);
        }
    }

    /**
     * What is wrong with [dir] against [pins], empty when nothing is. Only files named like [family] are looked at. A set that
     * is missing as a whole is a problem only when [required]: a clean clone builds without it.
     */
    public static List<String> problems(Map<String, String> pins, File dir, Pattern family, boolean required) throws IOException {
        List<String> bad = new ArrayList<>();
        if (pins.isEmpty()) {
            bad.add("no pinned files were found in the source: the check itself is broken");
            return bad;
        }
        TreeSet<String> staged = new TreeSet<>();
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) if (family.matcher(f.getName()).matches()) staged.add(f.getName());
        if (staged.isEmpty()) {
            if (required) bad.add("none of the " + pins.size() + " files is there");
            return bad;
        }
        for (Map.Entry<String, String> p : pins.entrySet()) {
            if (!staged.remove(p.getKey())) { bad.add(p.getKey() + " is missing"); continue; }
            String got = sha256(new File(dir, p.getKey()));
            if (!got.equals(p.getValue())) bad.add(p.getKey() + " is " + got.substring(0, 12) + ", the app pins " + p.getValue().substring(0, 12));
        }
        for (String extra : staged) bad.add(extra + " is not pinned");
        return bad;
    }

    public static List<String> ditProblems(String ditEngineKt, File ditlibs, boolean required) throws IOException {
        return problems(ditPins(ditEngineKt), ditlibs, Pattern.compile(".*\\.so"), required);
    }

    /** The music engines are a download, so none in jniLibs is right; a build that carries them carries all of them, as pinned. */
    public static List<String> musicProblems(String musicEngineKt, File jniLibs) throws IOException {
        return problems(musicPins(musicEngineKt), jniLibs, MUSIC_LIB, false);
    }

    private static final Pattern CORE_PIN = Pattern.compile("(?m)^([0-9a-f]{40}) ([0-9a-f]{64})\\s*$");

    /**
     * `libstable_diffusion_core.so` against `app/backend-core.txt`: the file itself, and that the pin was made from the
     * backend/ this checkout has ([tree], null outside git). Why: on 2026-12-24 a checkout still held the backend from before a
     * fix, and an APK from it would have lost that fix without a word.
     */
    public static List<String> coreProblems(String pinText, String tree, File so) throws IOException {
        List<String> bad = new ArrayList<>();
        Matcher m = CORE_PIN.matcher(pinText);
        if (!m.find()) {
            bad.add("app/backend-core.txt has no pin: the check itself is broken");
            return bad;
        }
        if (tree != null && !tree.equals(m.group(1)))
            bad.add("backend/ is " + tree.substring(0, 12) + ", the pinned library was built from " + m.group(1).substring(0, 12));
        if (!so.isFile()) bad.add(so.getName() + " is missing");
        else if (!sha256(so).equals(m.group(2)))
            bad.add(so.getName() + " is " + sha256(so).substring(0, 12) + ", the app pins " + m.group(2).substring(0, 12));
        return bad;
    }

    private static final Pattern FUSED_ON = Pattern.compile("getenv\\(\"NM_QWEN21_FUSED\"\\); *return e == nullptr \\|\\|");
    private static final Pattern FUSED_OFF_16 = Pattern.compile("!int8\\) *mapOf\\(QWEN21_FUSED_KEY to \"0\"\\)");

    /**
     * An engine whose list has Qwen Image 2.1's fused blocks on by itself needs an app that turns them off for the 16-bit mode: they
     * were checked in INT8 only. [patches] is the text of the engine's listed patches, [backendProcessKt] what sets a launch's environment.
     */
    public static List<String> fusedProblems(String patches, String backendProcessKt) {
        List<String> bad = new ArrayList<>();
        if (!patches.contains("NM_QWEN21_FUSED") || !FUSED_ON.matcher(patches).find()) return bad;
        boolean said = backendProcessKt.contains("QWEN21_FUSED_KEY = \"NM_QWEN21_FUSED\"") && FUSED_OFF_16.matcher(backendProcessKt).find();
        // Defined and never added to a launch is the same as missing.
        boolean used = backendProcessKt.contains("+ qwenFusedEnv(");
        if (!said || !used) bad.add("the engine fuses Qwen Image 2.1's blocks by itself (dit/240) and BackendProcess does not turn that off for 16-bit");
        return bad;
    }

    /**
     * SnapRef's strength and Art style came with dit/193. An older engine ignores both without a word, so an app that has them needs an
     * engine whose listed [patches] read the strength. Only that name marks dit/193: NM_SNAPREF_MODE is older (dit/190), Art style is a
     * new value of it. [appSources] is the text of the app's Kotlin files.
     */
    public static List<String> snapRefProblems(String patches, String appSources) {
        List<String> bad = new ArrayList<>();
        if (appSources.contains("\"NM_SNAPREF_STRENGTH\"") && !Pattern.compile("(?m)^\\+.*\"NM_SNAPREF_STRENGTH\"").matcher(patches).find())
            bad.add("the app offers SnapRef's strength and Art style, and no listed engine patch reads them (dit/193 does)");
        return bad;
    }

    /** The text of every Kotlin file below [dir]. */
    public static String kotlin(File dir) throws IOException {
        StringBuilder all = new StringBuilder();
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) {
            if (f.isDirectory()) all.append(kotlin(f));
            else if (f.getName().endsWith(".kt")) all.append(new String(Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8)).append('\n');
        }
        return all.toString();
    }

    /** The text of every patch [series] lists, read below [root]. */
    public static String listedPatches(File root, File series) throws IOException {
        StringBuilder all = new StringBuilder();
        for (String l : Files.readAllLines(series.toPath())) {
            String p = l.trim();
            if (!p.isEmpty() && !p.startsWith("#")) all.append(new String(Files.readAllBytes(new File(root, p).toPath()), java.nio.charset.StandardCharsets.UTF_8));
        }
        return all.toString();
    }

    public static String sha256(File f) throws IOException {
        try {
            StringBuilder s = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(f.toPath()))) s.append(String.format("%02x", b));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
