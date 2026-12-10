"""Regenerate core/src/main/resources/deinflect/ja-transforms.json from Yomitan.

Yomitan (https://github.com/yomidevs/yomitan) is GPL-3.0-or-later; the generated JSON is
a derived work and carries that license notice.

The rules are extracted by *parsing* japanese-transforms.js as text, never by executing
it. The file is very regular (one suffixInflection/wholeWordInflection call per line plus
two helper spreads), and the script fails loudly on anything it doesn't recognise, so a
future upstream format change can't silently drop rules.

Usage (from the repo root):
    SHA=64b4eba7acc5ab2702504d863832261eb4fee2c7
    mkdir -p /tmp/yomitan-src && curl -sSfo /tmp/yomitan-src/japanese-transforms.js \
      https://raw.githubusercontent.com/yomidevs/yomitan/$SHA/ext/js/language/ja/japanese-transforms.js
    python3 -I tools/yomitan-export/export_transforms.py /tmp/yomitan-src/japanese-transforms.js $SHA
"""

import ast
import json
import re
import sys
from pathlib import Path

OUT = Path("core/src/main/resources/deinflect/ja-transforms.json")

STR = r"'(?:[^'\\]|\\.)*'"
STR_RE = re.compile(STR)
LIST_RE = rf"\[(?:\s*{STR}\s*,?)*\s*\]"
RULE_RE = re.compile(
    rf"^\s*(suffixInflection|wholeWordInflection)\(({STR}), ({STR}), ({LIST_RE}), ({LIST_RE})\),$"
)
SPREAD_RE = re.compile(
    rf"^\s*\.\.\.(irregularVerbSuffixInflections|specialHonorificMasuInflections)\((.*)\),$"
)


def js_str(lit: str) -> str:
    # JS single-quoted literals here only use \' and \n escapes, which Python reads the same way.
    return ast.literal_eval(lit)


def js_list(lit: str) -> list:
    return [js_str(s) for s in STR_RE.findall(lit)]


def parse_const_array(src: str, name: str) -> list:
    m = re.search(rf"^const {name} = (\[.*?\]);$", src, re.M | re.S)
    if not m:
        raise SystemExit(f"const {name} not found")
    body = m.group(1)
    if body.lstrip("[").lstrip().startswith("["):  # array of pairs
        return [js_list(pair) for pair in re.findall(rf"\[{STR}, {STR}\]", body)]
    return js_list(body)


def parse_concat(expr: str, consts: dict) -> str:
    """Evaluate `'a' + ident + 'b'` (string literals and known string constants only)."""
    parts = []
    for tok in re.findall(rf"{STR}|[A-Za-z_]\w*|\+|\S", expr):
        if tok == "+":
            continue
        if tok.startswith("'"):
            parts.append(js_str(tok))
        elif tok in consts:
            parts.append(consts[tok])
        else:
            raise SystemExit(f"Unexpected token in description: {tok!r}")
    return "".join(parts)


def read_concat(lines: list, i: int, prefix: str):
    """Collect a `prefix ... ,` expression that may continue over lines ending in `+`."""
    buf = lines[i].strip()[len(prefix):]
    while buf.rstrip().endswith("+"):
        i += 1
        buf += " " + lines[i].strip()
    if not buf.endswith(",") and not buf.endswith(";"):
        raise SystemExit(f"Unterminated expression at line {i + 1}")
    return buf[:-1], i


def main():
    src_path, sha = Path(sys.argv[1]), sys.argv[2]
    src = src_path.read_text(encoding="utf-8")
    lines = src.splitlines()

    # Top-level string constants (descriptions) and verb lists used by the helpers.
    consts = {}
    for i, line in enumerate(lines):
        m = re.match(r"^const (\w+Description) = ", line)
        if m:
            expr, _ = read_concat(lines, i, f"const {m.group(1)} = ")
            consts[m.group(1)] = parse_concat(expr, consts)
    iku = parse_const_array(src, "ikuVerbs")
    godan_u = parse_const_array(src, "godanUSpecialVerbs")
    honorific = parse_const_array(src, "specialHonorificMasuVerbs")
    fu_te = parse_const_array(src, "fuVerbTeConjugations")

    def irregular(suffix, cin, cout):  # mirrors irregularVerbSuffixInflections
        rules = [("suffix", f"{v[0]}っ{suffix}", v, cin, cout) for v in iku]
        rules += [("suffix", f"{v}{suffix}", v, cin, cout) for v in godan_u]
        rules += [("suffix", f"{te}{suffix}", v, cin, cout) for v, te in fu_te]
        return rules

    def honorific_masu(cin, cout):  # mirrors specialHonorificMasuInflections
        return [("wholeWord", f"{v[:-1]}います", v, cin, cout) for v in honorific]

    # --- conditions block ---
    start = lines.index("const conditions = {")
    conditions, cur, i = {}, None, start + 1
    while lines[i] != "};":
        line = lines[i]
        if m := re.match(rf"^    ({STR}): \{{$", line):
            cur = js_str(m.group(1))
            conditions[cur] = {"name": None, "isDictionaryForm": None, "subConditions": []}
        elif m := re.match(rf"^        name: ({STR}),$", line):
            conditions[cur]["name"] = js_str(m.group(1))
        elif m := re.match(r"^        isDictionaryForm: (true|false),$", line):
            conditions[cur]["isDictionaryForm"] = m.group(1) == "true"
        elif m := re.match(rf"^        subConditions: ({LIST_RE}),$", line):
            conditions[cur]["subConditions"] = js_list(m.group(1))
        i += 1
    for cid, c in conditions.items():
        if c["name"] is None or c["isDictionaryForm"] is None:
            raise SystemExit(f"Incomplete condition {cid}")

    # --- transforms block ---
    start = next(i for i, l in enumerate(lines) if l == "    transforms: {")
    transforms, cur, in_rules = [], None, False
    i = start + 1
    while not lines[i].startswith("};"):
        line = lines[i]
        if m := re.match(rf"^        ({STR}): \{{$", line):
            cur = {"id": js_str(m.group(1)), "name": None, "description": None, "rules": []}
            transforms.append(cur)
        elif m := re.match(rf"^            name: ({STR}),$", line):
            cur["name"] = js_str(m.group(1))
        elif line.startswith("            description: "):
            expr, i = read_concat(lines, i, "description: ")
            cur["description"] = parse_concat(expr, consts)
        elif line == "            rules: [":
            in_rules = True
        elif in_rules and line == "            ],":
            in_rules = False
        elif in_rules:
            if m := RULE_RE.match(line):
                kind = "suffix" if m.group(1) == "suffixInflection" else "wholeWord"
                rules = [(kind, js_str(m.group(2)), js_str(m.group(3)), js_list(m.group(4)), js_list(m.group(5)))]
            elif m := SPREAD_RE.match(line):
                args = m.group(2)
                lists = [js_list(x) for x in re.findall(LIST_RE, args)]
                if m.group(1) == "irregularVerbSuffixInflections":
                    rules = irregular(js_str(STR_RE.match(args).group(0)), *lists)
                else:
                    rules = honorific_masu(*lists)
            elif line.strip():
                raise SystemExit(f"Unrecognised rule line {i + 1}: {line.strip()}")
            else:
                rules = []
            for kind, inflected, deinflected, cin, cout in rules:
                if re.search(r"[.*+?^${}()|\[\]\\]", inflected):
                    raise SystemExit(f"Regex metacharacter in {cur['id']}: {inflected}")
                for c in cin + cout:
                    if c not in conditions:
                        raise SystemExit(f"Unknown condition {c} in {cur['id']}")
                cur["rules"].append({"type": kind, "inflected": inflected, "deinflected": deinflected,
                                     "conditionsIn": cin, "conditionsOut": cout})
        i += 1

    rule_count = sum(len(t["rules"]) for t in transforms)
    out = {
        "_license": "Derived from Yomitan (https://github.com/yomidevs/yomitan), GPL-3.0-or-later. "
                    "Copyright (C) 2024-2026 Yomitan Authors.",
        "_source": f"yomidevs/yomitan@{sha} ext/js/language/ja/japanese-transforms.js",
        "_generatedBy": "tools/yomitan-export/export_transforms.py",
        "conditions": conditions,
        "transforms": transforms,
    }
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(out, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"Wrote {OUT}: {len(conditions)} conditions, {len(transforms)} transforms, {rule_count} rules")


if __name__ == "__main__":
    main()
