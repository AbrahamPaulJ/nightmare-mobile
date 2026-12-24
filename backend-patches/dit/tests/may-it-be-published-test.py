"""Every way an engine can come out untested must be refused. Run by dit-host-tests.yml."""
import importlib.util, os
s = importlib.util.spec_from_file_location("m", os.path.join(os.path.dirname(os.path.abspath(__file__)), "may-it-be-published.py"))
m = importlib.util.module_from_spec(s); s.loader.exec_module(m)

def needs(which, **r):
    d = {j: {"result": "success"} for j in ["build", "t-host"] + m.SIM}
    d.update({k.replace("_", "-"): {"result": v} for k, v in r.items()})
    d["which"] = {"result": "success", "outputs": {"list": which} if which else {}}
    return d

skipped = {j.replace("-", "_"): "skipped" for j in m.SIM}
assert m.problems(needs("series")) == []
assert m.problems(needs("series-gpu", **skipped)) == []           # the simulators are the NPU list's
assert len(m.problems(needs("series", **skipped))) == len(m.SIM)  # never ran
assert m.problems(needs("series", t_ops="failure")) == ["t-ops: failure"]
assert m.problems(needs("series", t_fa="cancelled")) == ["t-fa: cancelled"]
assert m.problems(needs("series-gpu", t_host="skipped", **skipped)) == ["t-host: NEVER RAN"]
assert m.problems(needs("series", build="failure"))
assert m.problems(needs("none", t_host="skipped", **skipped)) and m.problems(needs(None))
print("may-it-be-published: ok")
