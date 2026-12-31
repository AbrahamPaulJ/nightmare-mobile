"""test_classes.py -- the names of the test classes, read from the source. For test_lanes.py and test_pictures.py."""
import glob
import os
import re


def simple(name):
    return name.rsplit(".", 1)[-1]


def test_classes(src, last=False):
    """Full names of the top-level test classes under [src]: a class with a @Test, or one extending such a class
    (the Narrow* subclasses). ResultsFullscreenTest is left out unless [last]: app/build.gradle.kts runs it last of all, whatever
    the list says."""
    has_test, runnable, supers = {}, {}, {}
    top = re.compile(r"^((?:(?:open|abstract|internal|private|data) )*)class (\w+)([^\n{]*)", re.M)
    for path in glob.glob(os.path.join(src, "**", "*.kt"), recursive=True):
        text = open(path, encoding="utf-8").read()
        pkg = re.search(r"^package ([\w.]+)", text, re.M)
        prefix = pkg[1] + "." if pkg else ""
        decls = list(top.finditer(text))
        for i, m in enumerate(decls):
            body = text[m.start():decls[i + 1].start() if i + 1 < len(decls) else len(text)]
            sup = re.search(r":\s*([\w.]+)\(", m[3])
            has_test[prefix + m[2]] = re.search(r"@Test\b", body) is not None
            runnable[prefix + m[2]] = "abstract" not in m[1] and "private" not in m[1]
            supers[prefix + m[2]] = simple(sup[1]) if sup else ""
    tests = {n for n, t in has_test.items() if t}
    changed = True
    while changed:
        changed = False
        names = {simple(t) for t in tests}
        for n, sup in supers.items():
            if n not in tests and sup in names:
                tests.add(n)
                changed = True
    return {n for n in tests if runnable[n] and (last or simple(n) != "ResultsFullscreenTest")}
