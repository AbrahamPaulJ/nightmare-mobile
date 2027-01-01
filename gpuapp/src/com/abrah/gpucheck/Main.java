package com.abrah.gpucheck;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One screen: Start runs the parts one after another, each in a process of its own, and every line goes to a file at once. */
public class Main extends Activity {
    private static final long LIMIT_MS = 180_000;
    private static final String END = "End of the test.";

    private TextView text, status;
    private Button start, copy, share;
    private ProgressBar bar;
    private ScrollView scroll;
    private File file;
    private final StringBuilder shown = new StringBuilder();
    private volatile boolean running;
    private volatile boolean broken;  // the driver failed or crashed: nothing more is run on it
    private volatile int run;  // a run that was given up must not write any more
    private volatile String stopped;  // why, once somebody or something ended the run
    private volatile Process process;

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
        about.setText("Runs parts of an image model with made-up numbers on this phone's graphics chip, checks the answers and measures "
                + "the time. It takes up to 3 minutes, and the phone may stutter and get warm. Keep the app open until it is done.");
        about.setPadding(0, 0, 0, dp(12));
        root.addView(about);
        start = new Button(this);
        start.setOnClickListener(v -> {
            if (running) stop("Stopped by hand.");
            else begin();
        });
        root.addView(start, new LinearLayout.LayoutParams(-1, dp(56)));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax((int) LIMIT_MS);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        status = line(14);
        status.setPadding(0, dp(4), 0, dp(8));
        root.addView(status);
        scroll = new ScrollView(this);
        text = line(13);
        text.setTextIsSelectable(true);
        scroll.addView(text);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout row = new LinearLayout(this);
        copy = new Button(this);
        copy.setText("Copy");
        copy.setOnClickListener(v -> getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("GPU check", shown)));
        row.addView(copy, new LinearLayout.LayoutParams(0, dp(52), 1));
        share = new Button(this);
        share.setText("Share");
        share.setOnClickListener(v -> startActivity(Intent.createChooser(
                new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shown.toString()), null)));
        row.addView(share, new LinearLayout.LayoutParams(0, dp(52), 1));
        root.addView(row);
        TextView licence = line(13);
        licence.setText("Uses ML Drift by Google, Apache License 2.0. Tap for the licences.");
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
            if (!last.contains(END)) last += "The last run ended here, before its end.\n";
            shown.append(last);
            text.setText(last);
            status.setText("This is the last result.");
        }
        buttons();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (running) stop("Stopped, because the app was left.");
    }

    private void begin() {
        shown.setLength(0);
        text.setText("");
        file.delete();
        stopped = null;
        broken = false;
        running = true;
        final int me = ++run;
        buttons();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        final long t0 = SystemClock.elapsedRealtime();
        new Thread(() -> {
            try {
                parts(t0);
            } catch (Throwable e) {
                if (me == run) put("STOPPED: " + e);
            }
            if (me != run) return;
            if (stopped != null) put(stopped);
            put(END);
            headline();
            runOnUiThread(() -> over(stopped == null ? "Done. Please share the text below." : "Stopped. The text below can still be shared."));
        }).start();
        tick(t0);
    }

    private void over(String say) {
        running = false;
        status.setText(say);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buttons();
    }

    private void tick(long t0) {
        if (!running) return;
        long t = SystemClock.elapsedRealtime() - t0;
        bar.setProgress((int) Math.min(t, LIMIT_MS));
        if (t > LIMIT_MS + 5000) stop("Stopped, the 3 minutes are over.");
        bar.postDelayed(() -> tick(t0), 250);
    }

    private void stop(String why) {
        if (stopped == null) stopped = why;
        Process p = process;
        if (p != null) p.destroyForcibly();
        final int me = run;
        bar.postDelayed(() -> {
            if (!running || me != run) return;
            run++;  // stuck inside the driver: it cannot be ended from here
            put(stopped + " The graphics driver did not let go of the test. Please restart the phone before another try.");
            put(END);
            over("Please restart the phone.");
        }, 8000);
    }

    private void parts(long t0) throws Exception {
        put("GPU check " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName + " on " + Build.MANUFACTURER + " " + Build.MODEL
                + ", Android " + Build.VERSION.RELEASE + ", " + freeMb() + " MB of memory free");
        String a = part(t0, "1 of 5: is the answer right", "check tokens=1024 blocks=1 type=int8 sum32=1 lift=1 profile=1 top=0");
        if (a.contains("LoadOpenCL")) {
            put("This phone does not let apps use its graphics chip through OpenCL, so there is nothing to measure.");
            return;
        }
        part(t0, "2 of 5: are small numbers kept", "scales tokens=1024 type=int8 sum32=1 head=0");
        part(t0, "3 of 5: is the quicker way right too", "check tokens=1024 blocks=1 type=int8 lift=1 head=0 profile=0 top=0");
        String s = part(t0, "4 of 5: speed at 512", "speed tokens=1024 type=int8 sum32=1 lift=1 passes=3 top=6 head=0" + cut(a, 1024, 1024));
        double load = num(s, "load: ([0-9.]+) s"), pass = num(s, "one pass: ([0-9.]+) ms");
        if (stopped != null || broken) return;
        long left = LIMIT_MS - (SystemClock.elapsedRealtime() - t0);
        double need = load * 1600 + pass * 13;  // 1024 has four times the tokens and takes about six times as long; two passes
        if (pass <= 0) put("\n5 of 5: speed at 1024\nNot run, because the smaller size did not finish.");
        else if (need > left) put("\n5 of 5: speed at 1024\nNot run, it would take about " + Math.round(need / 1000) + " more seconds.");
        else part(t0, "5 of 5: speed at 1024", "speed tokens=4096 type=int8 sum32=1 lift=1 passes=3 top=6 head=0" + cut(s, 1024, 4096));
    }

    /** From the longest jobs of an earlier part to the cut of the next one. Without a measurement, the finest cut. */
    private static String cut(String before, int tokens, int next) {
        double ms = num(before, "longest layer job: ([0-9.]+) ms"), at = num(before, "layers cut at ([0-9]+) tokens");
        double att = num(before, "attention: ([0-9.]+) ms for a million");
        if (ms <= 0 || att <= 0) return " chunk=256 att=20";
        return " job=" + Math.round(ms * next / (at > 0 ? Math.min(at, tokens) : tokens)) + " att=" + att;
    }

    private String part(long t0, String name, String args) throws Exception {
        if (stopped != null || broken) return "";
        long left = (LIMIT_MS - (SystemClock.elapsedRealtime() - t0)) / 1000;
        put("\n" + name);
        if (left < 10) {
            put("Not run, the 3 minutes are over.");
            return "";
        }
        runOnUiThread(() -> status.setText("Part " + name));
        List<String> cmd = new ArrayList<>();
        cmd.add(getApplicationInfo().nativeLibraryDir + "/libgpu_check.so");
        for (String x : args.split(" ")) cmd.add(x);
        cmd.add("seconds=" + left);
        ProcessBuilder b = new ProcessBuilder(cmd).directory(getFilesDir()).redirectErrorStream(true);
        // A program started by an app finds no driver by itself: Android's linker lets it see /system only.
        b.environment().put("LD_LIBRARY_PATH", "/system/lib64:/vendor/lib64:/vendor/lib64/egl");
        process = b.start();
        if (stopped != null) process.destroyForcibly();
        StringBuilder out = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                out.append(l).append('\n');
                if (!l.equals("DONE")) put(l);
            }
        } catch (java.io.IOException e) {
            if (stopped == null) put("The test's own output broke off: " + e.getMessage());
        }
        int code = process.waitFor();
        process = null;
        if (stopped == null && (code > 128 || code == 6)) {
            broken = true;
            put((code > 128 ? "This part crashed (signal " + (code - 128) + ")." : "The graphics chip reported an error.") + " The rest is not run.");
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
    private synchronized void headline() {
        String all = read(file);  // the screen gets its lines a moment later
        String way = section(all, "1 of 5"), small = section(all, "2 of 5"), quick = section(all, "3 of 5");
        String line = "Result: " + (way.contains(" is RIGHT") && small.contains(" are RIGHT") && !small.contains(" are WRONG") ? "right answers"
                : verdict(way, "answers") + ", " + verdict(small, "small numbers")) + ", quicker way " + (quick.contains(" is RIGHT") ? "right" : quick.contains(" is WRONG") ? "WRONG" : "not checked")
                + ", " + step(section(all, "4 of 5"), "512") + ", " + step(section(all, "5 of 5"), "1024") + "\n\n";
        String t = line + all;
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
            scroll.post(() -> scroll.scrollTo(0, 0));
        });
    }

    private static String section(String all, String name) {
        int a = all.indexOf("\n" + name);
        if (a < 0) return "";
        int b = all.indexOf("\n\n", a + 1);
        return b < 0 ? all.substring(a) : all.substring(a, b);
    }

    private static String verdict(String s, String what) {
        return what + (s.contains("WRONG") ? " WRONG" : s.contains("RIGHT") ? " right" : " not checked");
    }

    private static String step(String s, String size) {
        double ms = num(s, "one pass: ([0-9.]+) ms");
        return ms <= 0 ? size + " not measured" : String.format(java.util.Locale.US, ms < 2000 ? "%.2f s a step at %s" : "%.1f s a step at %s", ms / 1000, size);
    }

    private void buttons() {
        start.setText(running ? "Stop" : "Start");
        bar.setVisibility(running ? View.VISIBLE : View.INVISIBLE);
        boolean has = !running && shown.length() > 0;
        copy.setEnabled(has);
        share.setEnabled(has);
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
