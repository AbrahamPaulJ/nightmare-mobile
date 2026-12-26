"""The last job of dit-engine.yml: may this engine be published? Reads the jobs' results from NEEDS, exit 1 when a test failed or never ran."""
import json, os, sys

SIM = ["t-sim", "t-fa", "t-w8a8", "t-ops", "t-apart", "t-snapref"]


def problems(needs):
    which = needs["which"].get("outputs", {}).get("list") or "none"
    result = lambda j: needs[j]["result"]
    bad = [] if result("build") == "success" else [f"the build: {result('build')}"]
    if which not in ("series", "series-gpu"):
        return bad + ["NO TEST RAN: the patch list is neither series nor series-gpu of this branch (or another source tree was asked for)"]
    for job in ["t-host"] + (SIM if which == "series" else []):
        if result(job) != "success":
            bad.append(f"{job}: {'NEVER RAN' if result(job) == 'skipped' else result(job)}")
    return bad


if __name__ == "__main__":
    needs = json.loads(os.environ["NEEDS"])
    bad = problems(needs)
    for b in bad:
        print(f"::error title=DO NOT PUBLISH THIS ENGINE::{b}")
    if not bad:
        print(f"All tests of {needs['which']['outputs']['list']} passed on this build's own patches.")
    sys.exit(1 if bad else 0)
