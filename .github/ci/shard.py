"""Print the --tests filters of one shard of the whole unit suite, one per line (.github/workflows/app-tests.yml).

    python .github/ci/shard.py <compiled test classes dir> <lanes.txt> <k> <n>

Every top-level class compiled from app/src/test goes to exactly one of n shards. The order is app/src/test/lanes.txt
(tools/test_lanes.py: the order Gradle hands classes to its 3 test JVMs, balanced from measured times), classes it
does not list follow alphabetically, and class number i goes to shard (i // 3) % n, so each shard keeps the lanes'
interleaving across its own 3 JVMs. ResultsFullscreenTest is left out: it has its own task (app/build.gradle.kts).
A class with a nested class (Outer$Inner) also gets the pattern Outer$*, so nested test classes run with it.
Helper classes that hold no test are listed too; Gradle runs only what is a test.
"""
import os
import sys

root, lanes_file, k, n = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])
top, nested = set(), set()
for d, _, files in os.walk(root):
    for f in files:
        if not f.endswith(".class"):
            continue
        name = os.path.relpath(os.path.join(d, f), root)[: -len(".class")].replace(os.sep, ".").replace("/", ".")
        outer, _, inner = name.partition("$")
        top.add(outer)
        if inner[:1].isupper():
            nested.add(outer)
top = {c for c in top if not c.endswith("ResultsFullscreenTest")}
if not top:
    sys.exit("no compiled test classes under %s" % root)

order = []
if os.path.exists(lanes_file):
    for line in open(lanes_file, encoding="utf-8"):
        c = line.strip()
        if c and not c.startswith("#") and c in top and c not in order:
            order.append(c)
order += sorted(top - set(order))

mine = [c for i, c in enumerate(order) if (i // 3) % n == k - 1]
for c in mine:
    print(c)
    if c in nested:
        print(c + "$*")
print("shard %d/%d: %d of %d classes" % (k, n, len(mine), len(order)), file=sys.stderr)
