# check.py OUT WANT...: story's lines against "encoded+kept" for each picture, e.g. 2+0 1+1
import re, sys
got = [f'{a}+{b}' for a, b in re.findall(r': drawn in .*?, (\d+) encoded, (\d+) kept', open(sys.argv[1]).read())]
print(sys.argv[1], got, 'as expected' if got == sys.argv[2:] else f'EXPECTED {sys.argv[2:]}'); sys.exit(got != sys.argv[2:])
