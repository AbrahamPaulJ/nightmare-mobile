"""Writes the prompts of two made-up chats for test_kept_prefix: p1.txt.. and, with a state told at the end of each newest message, c1.txt..

The shape is a chat client's: a long instruction with its tools, questions, tool calls and their answers. The answers before the newest question
are written anew, without their think block and with long tool answers dropped, so each prompt branches off inside the one before it.
"""
import json
import sys

out = sys.argv[1]
WORDS = "size steps seed prompt model file folder page title colour width height name".split()
tools = [
    {"type": "function", "function": {
        "name": f"{verb}_{noun}",
        "description": f"Use this to {verb} the {noun} the person speaks of. Say its id exactly as it was listed, never one you made up, and tell the person afterwards what changed.",
        "parameters": {"type": "object", "properties": {w: {"type": "string", "description": f"the {w} of the {noun}, left out when it stays"} for w in WORDS[i % 7:i % 7 + 4]}},
    }} for i, (verb, noun) in enumerate((v, n) for v in ("list", "open", "change", "remove") for n in ("notes", "photos", "songs"))
]
SYSTEM = "<|im_start|>system\n# Tools\n\nYou have access to the following functions:\n\n<tools>" + "".join("\n" + json.dumps(t) for t in tools) + """
</tools>

If you choose to call a function ONLY reply in this format:

<tool_call>
<function=example_name>
<parameter=example_parameter>
value
</parameter>
</function>
</tool_call>

You help a person keep their notes, photos and songs in order. Do one thing at a time. Answer in one short sentence.<|im_end|>
"""


def call(name, **args):
    body = "".join(f"<parameter={k}>\n{v}\n</parameter>\n" for k, v in args.items())
    return f"<tool_call>\n<function={name}>\n{body}</function>\n</tool_call>"


listed = json.dumps({"notes": [{"id": f"note_{i}", "title": f"Shopping for week {i}", "width": 40 + i, "colour": ["red", "blue", "green"][i % 3]} for i in range(14)]})
CHAT = [
    ("user", "Make the note for week 3 green, please."),
    ("assistant", call("list_notes")),
    ("tool", listed),
    ("assistant", call("change_notes", id="note_3", colour="green")),
    ("tool", '{"ok":true,"changed":"note_3"}'),
    ("assistant", "The note for week 3 is green now."),
    ("user", "And which notes are blue?"),
    ("assistant", call("list_notes", colour="blue")),
    ("tool", listed),
    ("assistant", "Weeks 1, 4, 7, 10 and 13 are blue."),
    ("user", "Remove the one for week 13."),
]
THINK = "<think>\n\n</think>\n\n"


def render(chat):
    newest = max(i for i, m in enumerate(chat) if m[0] == "user")
    text = SYSTEM
    for i, (who, words) in enumerate(chat):
        if who == "tool":
            if i < newest and len(words) > 300:
                words = "old answer dropped; call the tool again if you need it"
            text += f"<|im_start|>user\n<tool_response>\n{words}\n</tool_response><|im_end|>\n"
        else:
            text += f"<|im_start|>{who}\n" + (THINK if who == "assistant" and i > newest else "") + words + "<|im_end|>\n"
    return text + "<|im_start|>assistant\n" + THINK


for kind in "pc":
    n = 0
    for end in range(1, len(CHAT) + 1):
        if CHAT[end - 1][0] == "assistant":
            continue
        n += 1
        chat = CHAT[:end]
        if kind == "c":
            who, words = chat[-1]
            chat = chat[:-1] + [(who, words + "\n\n[The page now]\n" + json.dumps({"open": end, "seen": [7 * end, 3 * end]}))]
        with open(f"{out}/{kind}{n}.txt", "w", encoding="utf-8", newline="\n") as f:
            f.write(render(chat))
    print(kind, n, "prompts")
