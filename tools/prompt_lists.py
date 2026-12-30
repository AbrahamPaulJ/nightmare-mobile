"""The dice's prompt lists: written prompts -> one file per model and the index the app reads (PromptLists.kt).

    python -I -X utf8 tools/prompt_lists.py <folder with the written files> <output folder> <version>

Reads anima*.json and named*.json (Anima) and moss*.json (MOSS-Image): arrays of {id, text, shape, about, style?}.
Writes anima-<version>.json, moss-<version>.json and index.json. Nothing online. A text is never changed here: what is wrong is
named with its id, and then nothing is written.
"""
import hashlib, json, re, sys
from pathlib import Path

REPO = "https://huggingface.co/AbrahamPJ/nightmare-prompts/resolve/main/"
LISTS = {
    "anima": dict(
        name="Anima", files=("anima*.json", "named*.json"), count=360, words=(55, 150),
        source=dict(name="danbooru-tags-2024 (isek-ai)", url="https://huggingface.co/datasets/isek-ai/danbooru-tags-2024",
                    licence="CC0-1.0", changed="scenes picked from its tag sets, written anew")),
    "moss": dict(
        name="MOSS-Image", files=("moss*.json",), count=300, words=(55, 150),
        source=dict(name="open-image-preferences-v1-results (Data Is Better Together)",
                    url="https://huggingface.co/datasets/data-is-better-together/open-image-preferences-v1-results",
                    licence="Apache-2.0", changed="scenes picked from its prompts, written anew")),
}


def spread(rows):
    """The known characters (ids n...) evenly among the others."""
    named = [r for r in rows if r["id"].startswith("n")]
    rest = [r for r in rows if not r["id"].startswith("n")]
    if not named:
        return rest
    step, out = len(rest) / len(named), []
    for i, n in enumerate(named):
        out += rest[round(i * step):round((i + 1) * step)] + [n]
    return out


def wrong(family, rows, words):
    seen, texts = set(), {}
    for r in rows:
        i, t = r["id"], r["text"]
        say = []
        if not re.fullmatch(r"[a-z]\d{3}", i): say.append("odd id")
        if i in seen: say.append("id twice")
        seen.add(i)
        key = re.sub(r"\W+", " ", t.lower()).strip()
        if key in texts: say.append(f"same text as {texts[key]}")
        texts.setdefault(key, i)
        n = len(t.split())
        if not words[0] <= n <= words[1]: say.append(f"{n} words")
        if t != t.strip() or re.search(r"[\n\r\t]|  ", t): say.append("a line break or double space")
        if re.search("[\u2013\u2014]", t): say.append("a long dash")
        # The app escapes round brackets for Anima. A square or curly one, a backslash or a tag would be read as syntax.
        if re.search(r"[\[\]{}\\<>|]", t): say.append("syntax: " + "".join(sorted(set(re.findall(r"[\[\]{}\\<>|]", t)))))
        if t.count("(") != t.count(")"): say.append("an open bracket")
        if any(ord(c) < 32 or 0x200b <= ord(c) <= 0x200f or ord(c) == 0xfffd for c in t): say.append("an unprintable sign")
        if family == "anima" and not t.startswith("masterpiece, best quality, safe, "): say.append("no opening tags")
        if family == "moss" and re.match("masterpiece", t, re.I): say.append("tags in a sentence prompt")
        if say: yield i, say


def main(src, out, version):
    src, out, bad, made = Path(src), Path(out), 0, []
    for family, l in LISTS.items():
        rows = [r for p in l["files"] for f in sorted(src.glob(p)) for r in json.loads(f.read_text("utf8"))]
        if len(rows) != l["count"]:
            bad += 1; print(f"{family}: {len(rows)} prompts, not {l['count']}")
        for i, say in wrong(family, rows, l["words"]):
            bad += 1; print(f"{family} {i}: {', '.join(say)}")
        prompts = [dict(id=r["id"], text=r["text"], shape=r["shape"], about=r["about"], **({"style": r["style"]} if "style" in r else {}), **{"from": 0})
                   for r in spread(rows)]
        assert sorted(p["id"] for p in prompts) == sorted(r["id"] for r in rows)
        head = json.dumps(dict(format=1, family=family, version=version, count=len(prompts), sources=[l["source"]]), ensure_ascii=False)
        made.append((family, l["name"], len(prompts), (head[:-1] + ',\n"prompts": [\n' + ",\n".join(json.dumps(p, ensure_ascii=False) for p in prompts) + "\n]}\n").encode("utf8")))
        assert json.loads(made[-1][3])["count"] == len(prompts)
        w = sorted(len(p["text"].split()) for p in prompts)
        print(f"{family}: {len(prompts)} prompts, {len(made[-1][3])} bytes, words {w[0]} to {w[-1]}, middle {w[len(w) // 2]}")
    if bad:
        sys.exit(f"{bad} wrong, nothing written")
    out.mkdir(parents=True, exist_ok=True)
    index = []
    for family, name, count, data in made:
        f = f"{family}-{version}.json"
        (out / f).write_bytes(data)
        index.append(dict(family=family, name=name, version=version, count=count, bytes=len(data), sha256=hashlib.sha256(data).hexdigest(), url=REPO + f))
    (out / "index.json").write_bytes((json.dumps(dict(format=1, lists=index), ensure_ascii=False, indent=1) + "\n").encode("utf8"))
    print("written:", ", ".join(sorted(p.name for p in out.iterdir())))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], int(sys.argv[3]))
