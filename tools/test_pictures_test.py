"""test_pictures_test.py -- checks tools/test_pictures.py on a made-up tree: python -m unittest tools/test_pictures_test.py

What it guards: a picture is named as nobody's only after a full green run of the tests as they are now.
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest

TOOLS = os.path.dirname(os.path.abspath(__file__))


class TestPictures(unittest.TestCase):
    def setUp(self):
        self.root = os.path.realpath(tempfile.mkdtemp())
        self.app = os.path.join(self.root, "app")
        for n in ("test_pictures.py", "test_classes.py"):
            os.makedirs(os.path.join(self.root, "tools"), exist_ok=True)
            shutil.copy(os.path.join(TOOLS, n), os.path.join(self.root, "tools", n))
        self.kt = os.path.join(self.app, "src", "test", "java", "T.kt")
        self.write(self.kt, "package t\n\nopen class ATest {\n    @Test fun a() {}\n}\n\nclass NarrowATest : ATest()\n")
        os.utime(self.kt, (1, 1))
        for n in ("a.png", "narrow/a-w320.png"):
            self.picture(n)
        self.report("t.ATest")
        self.report("t.NarrowATest")
        self.asked("a.png", "narrow/a-w320.png")

    def tearDown(self):
        shutil.rmtree(self.root, ignore_errors=True)

    def write(self, path, text):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)

    def shot(self, name):
        return os.path.join(self.app, "src", "test", "screenshots", *name.split("/"))

    def picture(self, name):
        self.write(self.shot(name), "x")

    def report(self, name, skipped=0, red=0):
        self.write(os.path.join(self.app, "build", "test-results", "testDebugUnitTest", f"TEST-{name}.xml"),
                   f'<testsuite name="{name}" tests="1" skipped="{skipped}" failures="{red}" errors="0" time="1">\n</testsuite>\n')

    def asked(self, *names):
        self.write(os.path.join(self.app, "build", "test-results", "roborazzi", "debug", "results-summary.json"),
                   json.dumps({"results": [{"golden_file_path": self.shot(n), "type": "unchanged"} for n in names]}))

    def run_script(self, code, *args):
        r = subprocess.run([sys.executable, "-X", "utf8", os.path.join(self.root, "tools", "test_pictures.py"), *args],
                           capture_output=True, text=True, encoding="utf-8")
        self.assertEqual(code, r.returncode, r.stdout + r.stderr)
        return r.stdout

    def test_the_same_set(self):
        self.run_script(0)

    def test_a_picture_nobody_draws(self):
        self.picture("narrow/old-w360.png")
        self.assertIn("narrow/old-w360.png", self.run_script(1))
        self.assertTrue(os.path.exists(self.shot("narrow/old-w360.png")))
        self.run_script(0, "--delete")
        self.assertFalse(os.path.exists(self.shot("narrow/old-w360.png")))
        self.assertTrue(os.path.exists(self.shot("a.png")))

    def test_a_picture_that_is_not_there(self):
        self.asked("a.png", "narrow/a-w320.png", "b.png")
        self.assertIn("b.png", self.run_script(1, "--delete"))

    def test_a_drawn_picture_git_does_not_have(self):
        for c in (["init", "-q"], ["add", "app/src/test/screenshots/a.png"]):
            subprocess.run(["git", "-C", self.root, *c], check=True)
        self.assertIn("not in git", self.run_script(1))

    def refuses(self, words):
        self.picture("old.png")
        self.assertIn(words, self.run_script(2, "--delete"))
        self.assertTrue(os.path.exists(self.shot("old.png")))

    def test_a_filtered_run_deletes_nothing(self):
        os.remove(os.path.join(self.app, "build", "test-results", "testDebugUnitTest", "TEST-t.NarrowATest.xml"))
        self.refuses("t.NarrowATest")

    def test_a_red_run_deletes_nothing(self):
        self.report("t.ATest", red=1)
        self.refuses("t.ATest")

    def test_a_test_changed_after_the_run(self):
        os.utime(self.kt)
        os.utime(self.kt, (4e9, 4e9))
        self.refuses("newer")

    def test_a_skipped_test_is_named(self):
        self.report("t.ATest", skipped=1)
        self.picture("old.png")
        self.assertIn("t.ATest", self.run_script(1))


if __name__ == "__main__":
    unittest.main()
