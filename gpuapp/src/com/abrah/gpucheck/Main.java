package com.abrah.gpucheck;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One screen: does this phone's graphics chip draw a right picture? A test with made-up numbers comes first, and only where its answers are right is the
 * model fetched, rounded to 8 bit on the phone, and one fixed picture drawn. Each part is a process of its own, and every line goes to a file at once.
 */
public class Main extends Activity {
    private static final String END = "End of the test.";
    private static final Pattern STEP = Pattern.compile("^step ([0-9]+) of ([0-9]+)");

    private TextView text, status;
    private Button start, copy, share, sharePicture;
    private ImageView image;
    private ProgressBar bar;
    private ScrollView scroll;
    private File file;
    private final StringBuilder shown = new StringBuilder();
    private volatile boolean running;
    private volatile boolean drawing;  // the graphics chip is at work: leaving the app ends it
    private volatile boolean front;
    private volatile boolean broken;  // the driver failed or crashed: nothing more is run on it
    private volatile int run;  // a run that was given up must not write any more
    private volatile String stopped;  // why, once somebody or something ended the run
    private volatile Process process;
    private volatile Object now;  // the part that is running

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        file = new File(getFilesDir(), "result.txt");
        int p = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((v, i) -> {
            android.graphics.Insets s = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(p + s.left, p + s.top, p + s.right, p + s.bottom);
            return WindowInsets.CONSUMED;
        });
        TextView about = line(15);
        about.setText("Can this phone's graphics chip draw a picture with Anima? First a test of about a minute. Only if that is right, the app downloads the "
                + "model: 4.2 GB, so please use Wi-Fi. It needs 6.7 GB of free storage, and about 4 GB stay in use until you remove the app.\n\n"
                + "Then it draws one picture, which can take several minutes. The phone may stutter and get warm. Please keep the app open.");
        about.setPadding(0, 0, 0, dp(12));
        root.addView(about);
        start = new Button(this);
        start.setOnClickListener(v -> {
            if (running) {
                status.setText("Stopping");
                stop("Stopped by hand.");
            }
            else begin();
        });
        root.addView(start, new LinearLayout.LayoutParams(-1, dp(56)));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        status = line(14);
        status.setPadding(0, dp(4), 0, dp(8));
        root.addView(status);
        scroll = new ScrollView(this);
        text = line(13);
        text.setTextIsSelectable(true);
        LinearLayout in = new LinearLayout(this);
        in.setOrientation(LinearLayout.VERTICAL);
        image = new ImageView(this);
        image.setAdjustViewBounds(true);
        image.setContentDescription("The picture this phone drew");
        in.addView(image, new LinearLayout.LayoutParams(-1, -2));
        in.addView(text);
        scroll.addView(in);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout row = new LinearLayout(this);
        copy = new Button(this);
        copy.setText("Copy");
        copy.setOnClickListener(v -> getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("GPU check", shown)));
        row.addView(copy, new LinearLayout.LayoutParams(0, dp(52), 1));
        share = new Button(this);
        share.setText("Share text");
        share.setOnClickListener(v -> startActivity(Intent.createChooser(
                new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shown.toString()), null)));
        row.addView(share, new LinearLayout.LayoutParams(0, dp(52), 1));
        sharePicture = new Button(this);
        sharePicture.setText("Share picture");
        sharePicture.setOnClickListener(v -> {
            Uri u = Uri.parse("content://" + getPackageName() + ".picture/picture.png");
            Intent i = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            i.setClipData(ClipData.newRawUri("", u));
            startActivity(Intent.createChooser(i, null));
        });
        row.addView(sharePicture, new LinearLayout.LayoutParams(0, dp(52), 1.3f));
        row.setBaselineAligned(false);
        for (Button one : new Button[] {copy, share, sharePicture}) {  // large letters: smaller before they are cut off
            one.setMaxLines(1);
            one.setPadding(dp(6), 0, dp(6), 0);
            one.setAutoSizeTextTypeUniformWithConfiguration(8, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        }
        root.addView(row);
        TextView licence = line(13);
        licence.setText("Uses ML Drift by Google (Apache License 2.0) and downloads Anima by CircleStone Labs (non-commercial licence). Tap for the licences.");
        licence.setMinHeight(dp(48));
        licence.setGravity(android.view.Gravity.CENTER_VERTICAL);
        licence.setOnClickListener(v -> licences());
        root.addView(licence);
        setContentView(root);
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int dark = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;  // dark clock and icons on the light screen
        getWindow().getInsetsController().setSystemBarsAppearance(night ? 0 : dark, dark);

        String last = read(file);
        if (!last.isEmpty()) {
            boolean whole = last.contains(END);
            if (!whole) last += "The last run ended here, before its end.\n";
            shown.append(last);
            text.setText(last);
            status.setText(whole ? "This is the last result." : "The last run ended before its end. Please share the text below.");
            look();
        }
        buttons();
    }

    @Override
    protected void onStart() {
        super.onStart();
        front = true;
    }

    @Override
    protected void onStop() {
        super.onStop();
        front = false;
        if (running && drawing) stop("Stopped, because the app was left while the graphics chip was at work.");
    }

    private void begin() {
        shown.setLength(0);
        text.setText("");
        file.delete();
        picture().delete();
        image.setVisibility(View.GONE);
        stopped = null;
        broken = false;
        running = true;
        final int me = ++run;
        buttons();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        new Thread(() -> {
            try {
                parts();
            } catch (Throwable e) {
                if (me == run) put("STOPPED: " + e);
            }
            if (me != run) return;
            if (stopped != null) put(stopped);
            put(END);
            String r = headline();
            runOnUiThread(() -> {
                over(stopped != null ? "Stopped. Start goes on where it was. The text below can still be shared." : r + " Please share "
                        + (picture().exists() ? "the picture and the text." : "the text below."));
                look();
            });
        }).start();
    }

    private void over(String say) {
        running = false;
        drawing = false;
        now = null;
        bar.setIndeterminate(false);
        status.setText(say);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buttons();
    }

    /** The picture of this run, above the text. */
    private void look() {
        android.graphics.Bitmap b = picture().exists() ? BitmapFactory.decodeFile(picture().getPath()) : null;
        image.setVisibility(b == null ? View.GONE : View.VISIBLE);  // without one it would still be a square as wide as the screen, and the text below it out of sight
        image.setImageBitmap(b);
        scroll.post(() -> scroll.scrollTo(0, 0));
    }

    private File picture() {
        return new File(getFilesDir(), "picture.png");
    }

    private void say(String what, int of1000) {
        runOnUiThread(() -> {
            if (!running) return;
            status.setText(what);
            bar.setIndeterminate(of1000 < 0);
            if (of1000 >= 0) bar.setProgress(of1000);
        });
    }

    private void stop(String why) {
        if (stopped == null) stopped = why;
        Process p = process;
        if (p != null) p.destroyForcibly();
        final int me = run;
        bar.postDelayed(() -> {
            if (!running || me != run || !drawing) return;  // a download ends by itself
            run++;  // stuck inside the driver: it cannot be ended from here
            put(stopped + " The graphics driver did not let go of the test. Please restart the phone before another try.");
            put(END);
            over("Please restart the phone.");
        }, 8000);
    }

    private void parts() throws Exception {
        put("GPU check " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName + ", " + freeMb() + " MB of memory free, "
                + gb(getFilesDir().getUsableSpace()) + " GB of storage free");
        String way = "type=int8 sum32=1 lift=1";
        String a = part(180, "1 of 5: is the answer right", "check tokens=1024 blocks=1 " + way + " profile=1 top=0");
        if (a.contains("LoadOpenCL")) return;
        if (stopped == null && !a.contains(" is RIGHT")) {
            broken = false;  // a process of its own: another way gets its own try
            way += " i8conv=0";
            a = part(180, "1 of 5, another way: is the answer right", "check tokens=1024 blocks=1 " + way + " profile=1 top=0 head=0");
        }
        if (stopped != null || !a.contains(" is RIGHT")) return;
        String b = part(180, "2 of 5: are small numbers kept", "scales tokens=1024 " + way + " head=0");
        if (stopped != null || broken || !b.contains(" are RIGHT") || b.contains(" are WRONG")) return;
        linker(way);
        if (stopped != null || !model()) return;
        File d = getFilesDir();
        for (String n : new String[] {"words.safetensors", "decoder.safetensors"}) asset(n);
        part(2400, "5 of 5: the picture", "picture model=" + d + "/rows.safetensors words=" + d + "/words.safetensors decoder=" + d + "/decoder.safetensors png=" + picture()
                + " " + way + " parts=2 store=" + d + "/ready.bin kernels=" + d + "/kernels.bin floor=1024" + cut(a, 1024, 1024));
    }

    /** Nightmare Mobile downloads this program, and a downloaded one can only be started by Android's linker: does that one find the driver too? Its answer changes nothing here. */
    private void linker(String way) throws Exception {
        File copy = new File(getFilesDir(), "program");
        java.nio.file.Files.copy(new File(getApplicationInfo().nativeLibraryDir, "libgpu_check.so").toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        part(180, "2 of 5, once more, started as a downloaded program",
                ("/system/bin/linker64 " + copy + " check tokens=1024 blocks=1 " + way + " top=0 head=0 seconds=180").split(" "));
        broken = false;
        copy.delete();
    }

    /** The model in 8 bit, from an earlier run, or fetched from its makers' public place and rounded here. False: it is not there, and the text says why. */
    private boolean model() throws Exception {
        File d = getFilesDir(), rows = new File(d, "rows.safetensors"), whole = new File(d, "model.part"), good = new File(d, "model.ok");
        String[] m;  // address, size, sum, and the sum of what is made of it
        try (InputStream i = getAssets().open("model.txt")) {
            m = new String(i.readAllBytes(), StandardCharsets.UTF_8).trim().split("\\s+");
        }
        long size = Long.parseLong(m[1]);
        put("\n3 of 5: the model");
        if (good.exists() && rows.exists()) {
            put("It is there from an earlier run.");
            return true;
        }
        rows.delete();
        long had = whole.length(), need = size - had + size / 2 + 300_000_000L;
        if (d.getUsableSpace() < need) {
            put("STOPPED storage: " + gb(need) + " GB more are needed, " + gb(d.getUsableSpace()) + " GB are free.");
            return false;
        }
        long t0 = SystemClock.elapsedRealtime();
        if (!fetch(m[0], size, whole)) return false;
        put("downloaded " + gb(size - had) + " GB in " + (SystemClock.elapsedRealtime() - t0) / 1000 + " s");
        if (!m[2].equals(sum(whole, "Checking the download"))) {
            whole.delete();
            if (stopped == null) put("STOPPED download: the file is not the right one. Start fetches it again.");
            return false;
        }
        part(1200, "4 of 5: the model in 8 bit", "neutral", whole.getPath(), rows.getPath());
        if (stopped != null || !rows.exists()) return false;
        if (!m[3].equals(sum(rows, "Checking the model"))) {
            rows.delete();
            if (stopped == null) put("STOPPED model: this phone rounded it to other numbers than it should.");
            return false;
        }
        put("the same numbers as they should be");
        whole.delete();
        good.createNewFile();
        return true;
    }

    /** Goes on where it was after a lost connection, also in the next run. */
    private boolean fetch(String from, long size, File to) throws Exception {
        long last = SystemClock.elapsedRealtime();
        for (String why = ""; stopped == null; ) {
            long at = to.length();
            if (at == size) return true;
            if (at > size) to.delete();
            if (SystemClock.elapsedRealtime() - last > 600_000) {
                put("STOPPED download: nothing came for 10 minutes. " + why);
                return false;
            }
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(from).openConnection();
                c.setConnectTimeout(20_000);
                c.setReadTimeout(30_000);
                c.setRequestProperty("User-Agent", "gpu-check");
                c.setRequestProperty("Accept-Encoding", "identity");
                if (at > 0) c.setRequestProperty("Range", "bytes=" + at + "-");
                int code = c.getResponseCode();
                if (code >= 400 && code < 500 && code != 408 && code != 429) {
                    put("STOPPED download: the server answered " + code + ".");
                    return false;
                }
                if (code != 200 && code != 206) throw new java.io.IOException("the server answered " + code);
                try (InputStream i = c.getInputStream(); RandomAccessFile o = new RandomAccessFile(to, "rw")) {
                    if (code == 200) at = 0;  // it sends the whole file
                    o.setLength(at);
                    o.seek(at);
                    byte[] b = new byte[1 << 20];
                    long told = 0;
                    for (int n; stopped == null && (n = i.read(b)) > 0; ) {
                        o.write(b, 0, n);
                        at += n;
                        last = SystemClock.elapsedRealtime();
                        if (last - told > 500) {
                            told = last;
                            say("Downloading the model: " + gb(at) + " of " + gb(size) + " GB", (int) (at * 1000 / size));
                        }
                    }
                }
            } catch (java.io.IOException e) {
                why = e.toString();
                if (to.getParentFile().getUsableSpace() < 50_000_000L) {
                    put("STOPPED storage: it is full.");
                    return false;
                }
                say("No connection, trying again. " + gb(to.length()) + " of " + gb(size) + " GB are here.", (int) (to.length() * 1000 / size));
                SystemClock.sleep(3000);
            } finally {
                if (c != null) c.disconnect();
            }
        }
        return false;
    }

    private String sum(File f, String what) throws Exception {
        MessageDigest h = MessageDigest.getInstance("SHA-256");
        byte[] b = new byte[1 << 20];
        long done = 0, all = Math.max(1, f.length());
        try (InputStream i = new FileInputStream(f)) {
            for (int n; stopped == null && (n = i.read(b)) > 0; done += n) {
                h.update(b, 0, n);
                if (done % (64L << 20) < n) say(what, (int) (done * 1000 / all));
            }
        }
        StringBuilder s = new StringBuilder();
        for (byte x : h.digest()) s.append(String.format("%02x", x));
        return s.toString();
    }

    private void asset(String n) throws Exception {
        try (InputStream i = getAssets().open(n); FileOutputStream o = new FileOutputStream(new File(getFilesDir(), n))) {
            i.transferTo(o);
        }
    }

    private static String gb(long bytes) {
        return String.format(java.util.Locale.US, "%.1f", bytes / 1e9);
    }

    /** From the longest jobs of an earlier part to the cut of the next one. Without a measurement, the finest cut. */
    private static String cut(String before, int tokens, int next) {
        double ms = num(before, "longest layer job: ([0-9.]+) ms"), at = num(before, "layers cut at ([0-9]+) tokens");
        double att = num(before, "attention: ([0-9.]+) ms for a million");
        if (ms <= 0 || att <= 0) return " chunk=256 att=20";
        return " job=" + Math.round(ms * next / (at > 0 ? Math.min(at, tokens) : tokens)) + " att=" + att;
    }

    private String part(int seconds, String name, String args) throws Exception {
        List<String> l = new ArrayList<>();
        l.add("gpu_check");
        for (String x : args.split(" ")) l.add(x);
        l.add("seconds=" + seconds);
        return part(seconds, name, l.toArray(new String[0]));
    }

    /** One program, its name first. Ends by itself when its seconds are over, and is ended a little later where it does not. */
    private String part(int seconds, String name, String... cmd) throws Exception {
        if (stopped != null || broken) return "";
        boolean gpu = !cmd[0].equals("neutral");
        put("\n" + name);
        say("Part " + name, -1);
        while (gpu && !front && stopped == null) SystemClock.sleep(300);  // the download may have ended in the background
        if (stopped != null) return "";
        if (!cmd[0].startsWith("/")) cmd[0] = getApplicationInfo().nativeLibraryDir + "/lib" + cmd[0] + ".so";
        drawing = gpu;
        final Object me = new Object();
        now = me;
        bar.postDelayed(() -> {
            if (now == me) stop("Stopped, this part took longer than " + seconds / 60 + " minutes.");
        }, (seconds + 10) * 1000L);
        ProcessBuilder b = new ProcessBuilder(cmd).directory(getFilesDir()).redirectErrorStream(true);
        // A program started by an app finds no driver by itself: Android's linker lets it see /system only.
        b.environment().put("LD_LIBRARY_PATH", "/system/lib64:/vendor/lib64:/vendor/lib64/egl");
        process = b.start();
        if (stopped != null) process.destroyForcibly();
        StringBuilder out = new StringBuilder();
        int swaps = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                out.append(l).append('\n');
                Matcher s = STEP.matcher(l);
                if (s.find()) say("Drawing, step " + s.group(1) + " of " + s.group(2), 1000 * Integer.parseInt(s.group(1)) / Integer.parseInt(s.group(2)));
                if (!l.equals("DONE") && !(l.startsWith("swap: part") && ++swaps > 4)) put(l);  // two lines a step say nothing new
            }
        } catch (java.io.IOException e) {
            if (stopped == null) put("The test's own output broke off: " + e.getMessage());
        }
        int code = process.waitFor();
        process = null;
        now = null;
        drawing = false;
        if (stopped == null && (code > 128 || code == 6)) {
            broken = true;
            put((code > 128 ? "This part crashed (signal " + (code - 128) + ")." : "The graphics chip reported an error.") + "");
        } else if (stopped == null && code != 0) {
            put("This part ended early (code " + code + ").");
        }
        return out.toString();
    }

    private long freeMb() {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(m);
        return m.availMem >> 20;
    }

    private static double num(String s, String pattern) {
        Matcher m = Pattern.compile(pattern).matcher(s);
        return m.find() ? Double.parseDouble(m.group(1)) : 0;
    }

    /** To the file first, all the way to the storage, then to the screen: a phone that restarts keeps what was measured. */
    private synchronized void put(String l) {
        try (FileOutputStream f = new FileOutputStream(file, true)) {
            f.write((l + "\n").getBytes(StandardCharsets.UTF_8));
            f.getFD().sync();
        } catch (java.io.IOException e) {
            // the screen still has it
        }
        runOnUiThread(() -> {
            shown.append(l).append('\n');
            text.setText(shown);
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    /** One line a person understands, above the details. */
    private synchronized String headline() {
        String all = read(file), line = "Result: " + result(all), t = line + "\n\n" + all;  // the screen gets its lines a moment later
        File next = new File(getFilesDir(), "result.tmp");
        try (FileOutputStream o = new FileOutputStream(next)) {
            o.write(t.getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        } catch (java.io.IOException e) {
            next.delete();  // the details stay as they are
        }
        if (next.exists() && !next.renameTo(file)) next.delete();
        runOnUiThread(() -> {
            shown.setLength(0);
            shown.append(t);
            text.setText(t);
        });
        return line;
    }

    static String result(String all) {
        Matcher p = Pattern.compile("(?m)^picture: .* the whole ([0-9.]+) s").matcher(all);
        if (p.find()) {
            Matcher d = Pattern.compile("(?m)^step ([0-9]+) of .*: (-?[0-9.]+) dB").matcher(all);
            StringBuilder s = new StringBuilder("a picture was drawn in " + Math.round(Double.parseDouble(p.group(1))) + " seconds");
            while (d.find()) s.append(", step ").append(d.group(1)).append(" ").append(d.group(2)).append(" dB");
            return s + ".";
        }
        if (Pattern.compile("(?m)^Stopped").matcher(all).find()) return "stopped before the end.";
        if ((all + "\n2 of 5").split("\n2 of 5", 2)[0].contains("LoadOpenCL")) return "this phone does not let apps use its graphics chip this way.";
        String test = all.contains("\n3 of 5") ? all.substring(all.indexOf("\n3 of 5")) : "";
        if (!test.isEmpty())
            return test.contains("\n5 of 5") ? "the test was right, but the picture could not be drawn." : "the test was right, but the model could not be made ready.";
        if (all.contains(" are WRONG")) return "the chip works, but loses small numbers, so the picture would come out spoiled. Nothing was downloaded.";
        if (all.contains(" is WRONG")) return "the chip gives wrong answers. Nothing was downloaded.";
        if (Pattern.compile("(?mi)^STOPPED .*(build|compil)").matcher(all).find()) return "this phone's graphics chip could not build the programs. Nothing was downloaded.";
        return "the graphics chip could not finish the test. Nothing was downloaded.";
    }

    private void buttons() {
        start.setText(running ? "Stop" : "Start");
        bar.setVisibility(running ? View.VISIBLE : View.INVISIBLE);
        boolean has = !running && shown.length() > 0;
        copy.setEnabled(has);
        share.setEnabled(has);
        sharePicture.setEnabled(has && picture().exists());
    }

    private void licences() {
        try (InputStream i = getAssets().open("licences.txt")) {
            TextView t = line(12);
            t.setText(new String(i.readAllBytes(), StandardCharsets.UTF_8));
            t.setPadding(dp(20), dp(12), dp(20), dp(12));
            ScrollView s = new ScrollView(this);
            s.addView(t);
            new AlertDialog.Builder(this).setTitle("Licences").setView(s).setPositiveButton("Close", null).show();
        } catch (Exception e) {
            status.setText("The licences could not be read: " + e);
        }
    }

    private static String read(File f) {
        if (!f.exists()) return "";
        try (InputStream i = new FileInputStream(f)) {
            return new String(i.readAllBytes(), StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return "";
        }
    }

    private TextView line(int sp) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
