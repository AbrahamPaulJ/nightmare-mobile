"""test_lanes_test.py -- checks tools/test_lanes.py on a made-up tree: python -m unittest tools/test_lanes_test.py

What it guards (review 2026-12-24, suite-time-1 and -6): a filtered rerun must not become lanes.txt, a kept full run
is read after one, a full-size run that missed over a tenth of the classes is refused, and --check fails when
lanes.txt misses more than a few test classes. Since 2026-12-29 also: one graphics mode in each JVM, and no more Compose
classes in one than an Android bears.
"""
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "test_lanes.py")
CLASSES = 220  # above the script's FULL (200)


def xml(folder, name, seconds):
    os.makedirs(folder, exist_ok=True)
    with open(os.path.join(folder, f"TEST-{name}.xml"), "w", encoding="utf-8") as f:
        f.write(f'<testsuite name="{name}" tests="1" skipped="0" failures="0" errors="0" time="{seconds}">\n</testsuite>\n')


class TestLanes(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()
        os.makedirs(os.path.join(self.root, "tools"))
        shutil.copy(SCRIPT, os.path.join(self.root, "tools", "test_lanes.py"))
        shutil.copy(os.path.join(os.path.dirname(SCRIPT), "test_classes.py"), os.path.join(self.root, "tools"))
        os.makedirs(os.path.join(self.root, "app"))
        self.forks(30)
        self.names = self.tree(CLASSES)
        self.lanes = os.path.join(self.root, "app", "src", "test", "lanes.txt")
        self.live = os.path.join(self.root, "app", "build", "test-results", "testDebugUnitTest")

    def forks(self, every):
        with open(os.path.join(self.root, "app", "build.gradle.kts"), "w", encoding="utf-8") as f:
            f.write(f"tasks {{\n    maxParallelForks = 3\n    forkEvery = {every}\n}}\n")

    def kinds(self):
        """220 classes: 30 native and 15 default ones that compose, 75 default ones that do not, the rest plain. Some take
        their kind from the class they extend. Returns name to (mode, composes)."""
        out, body = {}, "package t\n\n"
        for i in range(CLASSES):
            mode = "native" if i < 30 else "default" if i < 120 else None
            draws = i < 45
            name = f"C{i:03d}Test"
            if i in (7, 37):  # a narrow copy of the class before it
                body += f"@Config(qualifiers = \"w360dp\")\nclass {name} : C{i - 1:03d}Test()\n\n"
            else:
                body += "@RunWith(RobolectricTestRunner::class)\n" if mode else ""
                body += "@GraphicsMode(GraphicsMode.Mode.NATIVE)\n" if mode == "native" else ""
                body += f"open class {name} {{\n" + ("    val rule = createComposeRule()\n" if draws else "") + "    @Test fun a() {}\n}\n\n"
            out["t." + name] = (mode, draws)
        with open(os.path.join(self.root, "app", "src", "test", "java", "t", "All.kt"), "w", encoding="utf-8") as f:
            f.write(body)
        for i, n in enumerate(out):
            xml(os.path.join(self.root, "app", "build", "test-times", "20261224-0100"), n, 1 + i * 7 % 11)
        return out

    def tree(self, count):
        """A source tree of [count] test classes and one helper; returns their full names."""
        src = os.path.join(self.root, "app", "src", "test", "java", "t")
        os.makedirs(src, exist_ok=True)
        body = "package t\n\n" + "".join(f"class C{i:03d}Test {{\n    @Test fun a() {{}}\n}}\n\n" for i in range(count))
        body += "class Helper {\n    fun b() {}\n}\n"
        with open(os.path.join(src, "All.kt"), "w", encoding="utf-8") as f:
            f.write(body)
        return [f"t.C{i:03d}Test" for i in range(count)]

    def tearDown(self):
        shutil.rmtree(self.root, ignore_errors=True)

    def run_script(self, *args):
        return subprocess.run([sys.executable, os.path.join(self.root, "tools", "test_lanes.py"), *args],
                              capture_output=True, text=True)

    def listed(self):
        with open(self.lanes, encoding="utf-8") as f:
            return [s.strip() for s in f if s.strip() and not s.startswith("#")]

    def test_a_kept_full_run_is_read_after_a_filtered_rerun_and_new_classes_join(self):
        kept = os.path.join(self.root, "app", "build", "test-times", "20261224-0100")
        for i, n in enumerate(self.names[:215]):  # 5 classes added after it: they join at a median time
            xml(kept, n, 1 + i % 7)
        for n in self.names[:8]:  # the --tests rerun that replaced the live folder
            xml(self.live, n, 2)
        r = self.run_script()
        self.assertEqual(0, r.returncode, r.stdout + r.stderr)
        self.assertEqual(sorted(self.names), sorted(self.listed()))

    def test_a_partial_run_never_becomes_the_order(self):
        with open(self.lanes, "w", encoding="utf-8") as f:
            f.write("# old\n" + "\n".join(self.names) + "\n")
        for n in self.names[:8]:
            xml(self.live, n, 2)
        r = self.run_script()
        self.assertNotEqual(0, r.returncode, r.stdout)
        self.assertEqual(self.names, self.listed())

    def test_a_full_size_run_that_missed_many_classes_never_becomes_the_order(self):
        # ⚠ Over FULL, so the script reaches its 90% guard: 205 measured of 260 is 55 unmeasured, over a tenth.
        names = self.tree(260)
        with open(self.lanes, "w", encoding="utf-8") as f:
            f.write("# old\n" + "\n".join(names) + "\n")
        kept = os.path.join(self.root, "app", "build", "test-times", "20261224-0100")
        for n in names[:205]:
            xml(kept, n, 2)
        r = self.run_script()
        self.assertNotEqual(0, r.returncode, r.stdout + r.stderr)
        self.assertIn("measured 205 of 260", r.stderr)
        self.assertEqual(names, self.listed())

    def test_each_jvm_has_one_graphics_mode_and_few_compose_classes(self):
        kinds = self.kinds()
        r = self.run_script()
        self.assertEqual(0, r.returncode, r.stdout + r.stderr)
        order = self.listed()
        self.assertEqual(sorted(kinds), sorted(order))
        modes, most = set(), 0
        for lane in range(3):  # as Gradle hands them out: class k to worker k mod 3, a new JVM every 30
            mine = order[lane::3]
            for at in range(0, len(mine), 30):
                jvm = [kinds[n] for n in mine[at:at + 30]]
                here = {mode for mode, _ in jvm if mode}
                self.assertLessEqual(len(here), 1, f"worker {lane}, from {at}: {here}")
                modes |= here
                most = max(most, sum(draws for _, draws in jvm))
        self.assertEqual({"native", "default"}, modes)
        self.assertLessEqual(most, 8)

    def test_the_first_class_of_each_jvm_stays_first(self):
        # Its measured time holds the JVM's start: behind another class it would be shorter, and the class now in front longer.
        kinds = self.kinds()
        self.forks(28)
        self.assertEqual(self.run_script().returncode, 0)
        def heads():
            order = open(self.lanes, encoding="utf-8").read().split("\n")[1:-1]
            return {c for i in range(3) for c in order[i::3][::28] if kinds[c][0]}  # an Android is what takes the time
        before = heads()
        for i, n in enumerate(sorted(before)):  # the starts of this order's JVMs, none the longest class any more
            xml(os.path.join(self.root, "app", "build", "test-times", "20261224-0100"), n, 0.5)
        self.assertEqual(self.run_script().returncode, 0)
        self.assertEqual(before - heads(), set())

    def test_too_many_compose_classes_for_the_jvms_is_said_and_writes_nothing(self):
        self.kinds()
        self.forks(80)  # three JVMs for 45 classes that compose
        r = self.run_script()
        self.assertNotEqual(0, r.returncode, r.stdout)
        self.assertIn("lower forkEvery", r.stderr)
        self.assertFalse(os.path.exists(self.lanes))

    def test_check_fails_when_lanes_miss_many_classes(self):
        with open(self.lanes, "w", encoding="utf-8") as f:
            f.write("\n".join(self.names[:200]) + "\n")
        r = self.run_script("--check")
        self.assertEqual(1, r.returncode, r.stdout + r.stderr)
        self.assertIn("20 of 220", r.stdout)
        with open(self.lanes, "w", encoding="utf-8") as f:
            f.write("\n".join(self.names[:215]) + "\n")
        self.assertEqual(0, self.run_script("--check").returncode)


if __name__ == "__main__":
    unittest.main()
