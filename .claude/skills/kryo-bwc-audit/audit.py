#!/usr/bin/env python3
"""Kryo backward-compatibility audit.

Verifies that every class serialized through evitaDB's `SerialVersionBasedSerializer`
whose format changed since the previous released version has its `serialVersionUID`
bumped exactly once, and that a matching backward-compatible (BWC) reader is registered
in *every* Kryo configurer that registers the class.

Mechanism recap (see SKILL.md): `SerialVersionBasedSerializer` stamps the target class's
own `serialVersionUID` on write; on read, a stamp != current UID with no BWC reader for
that stamp throws `StoredVersionNotSupportedException`. Kryo's `DefaultClassResolver`
registers by class with last-write-wins semantics, so when two configurers register the
same class into one composed kryo, the later registration's reader set is the effective
one — a reader present in only one of them can be silently overridden.

Usage:
    python3 audit.py [--prev <ref>] [--fork <ref>] [--repo <path>]

    --prev  previous released git ref (default: auto-detect newest release_* branch)
    --fork  dev fork point that current work branched from — catches "orphaned dev UID"
            cases where a class churned in dev after the release (default: merge-base of
            HEAD and origin/dev, falling back to dev)
    --repo  repository root (default: current working directory)

Exit code is 0 when no problems are found, 1 for findings, and 2 for baseline or argument
errors. The report lists every registered class with its UID at each ref and a verdict.
The FINDINGS section enumerates only the problems.
"""
import argparse
import os
import re
import subprocess
import sys

# Registrations are parsed from whole-file text with balanced parentheses, so a serializer built with
# arguments (`new FooSerializer(this.keyCompressor)`) and a registration spread over several lines are read
# like any other. Comments and string literals are blanked first (see `blank`), so a commented-out
# registration is not counted and a comment between two chained readers does not end the chain.
SVBS_RE = re.compile(r"\bnew\s+SerialVersionBasedSerializer\s*<[^<>]*>\s*\(")
CHAIN_RE = re.compile(r"\s*\.\s*addBackwardCompatibleSerializer\s*\(")
BWC_CALL_RE = re.compile(r"\.\s*addBackwardCompatibleSerializer\s*\(")
NEW_ARG_RE = re.compile(r"\s*new\s+([\w.]+)\s*(?:<[^<>]*>)?\s*\(.*\)\s*", re.S)
CLASS_ARG_RE = re.compile(r"\s*([\w.]+)\.class\s*")
UID_ARG_RE = re.compile(r"\s*(-?\d+)L\s*")
UID_RE = re.compile(r"serialVersionUID\s*=\s*(-?\d+)L")
COMMENT_OR_LITERAL_RE = re.compile(
    r'//[^\n]*|/\*.*?\*/|"""(?:\\.|[^\\])*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\'', re.S)


def blank(text, literals=False):
    """Replace every comment (and, with `literals`, every string or char literal) by spaces, keeping each
    newline, so offsets and line numbers in the result match the original text."""
    def repl(m):
        s = m.group()
        if literals or s.startswith("/"):
            return re.sub(r"[^\n]", " ", s)
        return s
    return COMMENT_OR_LITERAL_RE.sub(repl, text)


def code_tokens(text):
    """The tokens of a Java source without its comments - a JavaDoc or whitespace edit leaves them unchanged."""
    return re.findall(r"\w+|[^\w\s]", blank(text))


def balanced_args(code, open_pos):
    """Split the argument list opened by the `(` at `open_pos` on its top-level commas. Returns
    (args, close_pos), or None when the parenthesis never closes. `code` must come from `blank(..., True)`."""
    depth, start, args = 0, open_pos + 1, []
    for i in range(open_pos, len(code)):
        c = code[i]
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
            if depth == 0:
                args.append(code[start:i])
                return args, i
        elif c == "," and depth == 1:
            args.append(code[start:i])
            start = i + 1
    return None


def line_of(code, pos):
    return code.count("\n", 0, pos) + 1


def sh(args, repo):
    return subprocess.run(args, cwd=repo, capture_output=True, text=True)


def detect_prev_release(repo):
    out = sh(["git", "branch", "-a", "--list", "*release_*", "--format=%(refname)"], repo).stdout
    branches = []
    for ref in out.splitlines():
        is_local = ref.startswith("refs/heads/")
        prefix = "refs/heads/" if is_local else "refs/remotes/"
        name = ref[len(prefix):]
        m = re.search(r"release_(\d{4})-(\d+)", name)
        if m:
            branches.append((int(m.group(1)), int(m.group(2)), is_local, name))
    if not branches:
        return None
    return max(branches)[-1]


def detect_fork(repo):
    for base in ("origin/dev", "dev"):
        r = sh(["git", "merge-base", "HEAD", base], repo)
        if r.returncode == 0 and r.stdout.strip():
            return r.stdout.strip()
    return None


def discover_configurers(repo):
    out = sh(["git", "grep", "-l", "SerialVersionBasedSerializer", "--", "*.java"], repo).stdout
    files = []
    for f in out.splitlines():
        if "/test/" in f or f.endswith("SerialVersionBasedSerializer.java"):
            continue
        # only files that actually *register* something (contain the constructor call)
        try:
            with open(os.path.join(repo, f)) as fh:
                if SVBS_RE.search(blank(fh.read(), literals=True)):
                    files.append(f)
        except OSError:
            pass
    return sorted(files)


def all_java_paths(repo):
    return set(sh(["git", "ls-files", "*.java"], repo).stdout.splitlines())


def build_path_index(repo, paths):
    idx = {}
    for p in paths:
        idx.setdefault(os.path.basename(p)[:-5], []).append(p)
    return idx


def parse_imports(cf, repo):
    """Return (explicit {simpleName: fqn}, wildcard [package]) for a configurer file."""
    explicit, wildcards = {}, []
    with open(os.path.join(repo, cf)) as f:
        for line in f:
            m = re.match(r"\s*import\s+([\w.]+)\.(\w+)\s*;", line)
            if m:
                explicit[m.group(2)] = m.group(1) + "." + m.group(2)
                continue
            w = re.match(r"\s*import\s+([\w.]+)\.\*\s*;", line)
            if w:
                wildcards.append(w.group(1))
    return explicit, wildcards


def fqn_to_path(fqn, paths):
    suffix = "/" + fqn.replace(".", "/") + ".java"
    for p in paths:
        if p.endswith(suffix) and "/src/main/java/" in p:
            return p
    return None


def resolve_path(cls, explicit, wildcards, paths, idx):
    """Resolve a registered simple class name to its source path, disambiguating via the
    registering configurer's imports (explicit first, then wildcard packages), falling back
    to a best-effort index lookup. Returns (path|None, confident:bool)."""
    if cls in explicit:
        p = fqn_to_path(explicit[cls], paths)
        if p:
            return (p, True)
    for wp in wildcards:
        p = fqn_to_path(wp + "." + cls, paths)
        if p:
            return (p, True)
    cands = idx.get(cls, [])
    prod = [p for p in cands if "/src/main/java/" in p]
    api = [p for p in prod if "evita_api/" in p]
    chosen = (api or prod or cands or [None])[0]
    # confident only when the name is unambiguous
    return (chosen, len(prod) == 1)


def uid_at(path, ref, repo):
    """(uid:str|None, exists:bool). ref=None means working tree."""
    if path is None:
        return (None, False)
    if ref is None:
        try:
            with open(os.path.join(repo, path)) as f:
                txt = f.read()
        except FileNotFoundError:
            return (None, False)
    else:
        r = sh(["git", "show", f"{ref}:{path}"], repo)
        if r.returncode != 0:
            return (None, False)
        txt = r.stdout
    m = UID_RE.search(txt)
    return (m.group(1), True) if m else (None, True)


def serializer_changed(serializer_cls, compare_ref, explicit, wildcards, paths, idx, repo):
    """True if the current serializer code differs from the fork ref (i.e. this branch
    changed it). Comments and whitespace are ignored, so a JavaDoc edit is not a change.
    Dated snapshot serializers (_YYYY_M) are never 'current'."""
    if re.search(r"_20\d{2}_\d+$", serializer_cls):
        return False
    path, _ = resolve_path(serializer_cls, explicit, wildcards, paths, idx)
    if path is None:
        return False
    r = sh(["git", "show", f"{compare_ref}:{path}"], repo)
    if r.returncode != 0:
        return True  # the serializer did not exist at compare_ref
    try:
        with open(os.path.join(repo, path)) as f:
            current = f.read()
    except FileNotFoundError:
        return True
    return code_tokens(r.stdout) != code_tokens(current)


def parse_registrations(configurers, repo):
    """Return (registrations, unparsed). Every `new SerialVersionBasedSerializer<>(...)` and every
    `.addBackwardCompatibleSerializer(...)` in a configurer either becomes part of a registration or lands
    in `unparsed` as (configurer, line, what) - the audit must never pass over one it did not understand."""
    regs, unparsed = [], []
    for cf in configurers:
        name = os.path.basename(cf)
        explicit, wildcards = parse_imports(cf, repo)
        with open(os.path.join(repo, cf)) as f:
            code = blank(f.read(), literals=True)
        chained = set()  # end offsets of the reader calls consumed as part of a registration
        for m in SVBS_RE.finditer(code):
            parsed = balanced_args(code, m.end() - 1)
            ser = cls = None
            if parsed and len(parsed[0]) == 2:
                ser = NEW_ARG_RE.fullmatch(parsed[0][0])
                cls = CLASS_ARG_RE.fullmatch(parsed[0][1])
            if not (ser and cls):
                unparsed.append((name, line_of(code, m.start()),
                                 "registration not understood - its class is not checked"))
                continue
            cur = {"configurer": name, "cls": cls.group(1).split(".")[-1],
                   "serializer": ser.group(1).split(".")[-1], "bwc": [],
                   "explicit": explicit, "wildcards": wildcards}
            regs.append(cur)
            pos = parsed[1] + 1
            while b := CHAIN_RE.match(code, pos):
                reader = balanced_args(code, b.end() - 1)
                uid = reader and len(reader[0]) == 2 and UID_ARG_RE.fullmatch(reader[0][0])
                if not (uid and NEW_ARG_RE.fullmatch(reader[0][1])):
                    break  # left unclaimed, so the sweep below reports it
                chained.add(b.end())
                cur["bwc"].append(uid.group(1))
                pos = reader[1] + 1
        # a reader attached any other way - through a variable, a helper, a UID constant - is invisible to the
        # registration it belongs to, so it would read as missing; make that a finding rather than a guess
        for b in BWC_CALL_RE.finditer(code):
            if b.end() not in chained:
                unparsed.append((name, line_of(code, b.start()),
                                 "backward-compatible reader not chained onto a registration - it is not counted"))
    return regs, unparsed


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--prev")
    ap.add_argument("--fork")
    ap.add_argument("--repo", default=os.getcwd())
    args = ap.parse_args()
    repo = os.path.abspath(args.repo)

    prev = args.prev if args.prev is not None else detect_prev_release(repo)
    fork = args.fork if args.fork is not None else detect_fork(repo)
    if prev is None:
        print("ERROR: could not detect a previous release ref; pass --prev", file=sys.stderr)
        return 2
    if fork is None:
        print("ERROR: could not detect a fork ref from origin/dev or dev; pass --fork", file=sys.stderr)
        return 2
    for label, ref in (("previous release", prev), ("fork", fork)):
        if sh(["git", "rev-parse", "--verify", "-q", "--end-of-options", f"{ref}^{{commit}}"], repo).returncode:
            print(f"ERROR: {label} ref {ref!r} does not resolve to a commit", file=sys.stderr)
            return 2
    print(f"repo : {repo}")
    print(f"prev : {prev}   (previously released)")
    print(f"fork : {fork}   (dev fork point / orphan anchor)")

    paths = all_java_paths(repo)
    idx = build_path_index(repo, paths)
    configurers = discover_configurers(repo)
    print(f"configurers scanned: {', '.join(os.path.basename(c) for c in configurers)}")
    regs, unparsed = parse_registrations(configurers, repo)
    print(f"registrations parsed: {len(regs)}, backward-compatible readers: {sum(len(r['bwc']) for r in regs)}, "
          f"not understood: {len(unparsed)}\n")

    # class -> list of registrations (for the multi-configurer override check)
    by_class = {}
    for r in regs:
        by_class.setdefault(r["cls"], []).append(r)

    findings = []
    notes = []
    header = f"{'CLASS':<52} {'configurer':<34} {'prev':>21} {'fork':>21} {'cur':>21}  verdict"
    print(header)
    print("-" * len(header))
    for reg in regs:
        cls = reg["cls"]
        path, confident = resolve_path(cls, reg["explicit"], reg["wildcards"], paths, idx)
        prev_uid, prev_ex = uid_at(path, prev, repo)
        fork_uid, fork_ex = uid_at(path, fork, repo)
        cur_uid, cur_ex = uid_at(path, None, repo)
        keys = set(reg["bwc"])

        required = set()
        if prev_ex and prev_uid and prev_uid != cur_uid:
            required.add(prev_uid)
        if fork_ex and fork_uid and fork_uid != cur_uid:
            required.add(fork_uid)
        missing = required - keys

        ser_changed = serializer_changed(
            reg["serializer"], fork, reg["explicit"], reg["wildcards"], paths, idx, repo)
        silent = ser_changed and cur_uid is not None and cur_uid == prev_uid  # limb 2

        # A registered class the tool cannot pin to a serialVersionUID is a *blocking* condition:
        # a safety gate must fail loud when it cannot verify, never pass silently (a mis-resolved or
        # UID-less class could hide a real orphan). Only a stable UID-less class (unchanged
        # serializer) is downgraded to a note for a human to eyeball.
        if path is None:
            # Unresolvable = nested class (no standalone file) or a name the resolver missed. Block only
            # when the serializer changed on this branch (a real, unverifiable change signal); a stable
            # one is a note. Nested-class UIDs live in the enclosing file and are not extracted reliably.
            verdict = ("*** UNVERIFIED: cannot resolve source (serializer changed on this branch)"
                       if ser_changed
                       else "unresolved source (nested/UID-less; serializer unchanged — verify manually)")
        elif not confident and cur_uid is None:
            verdict = "*** UNVERIFIED: ambiguous class name, no serialVersionUID found"
        elif cur_uid is None:
            verdict = ("*** UNVERIFIED: no explicit serialVersionUID and serializer changed"
                       if ser_changed
                       else "no explicit serialVersionUID (unchanged — verify not format-versioned)")
        elif not prev_ex and not fork_ex:
            verdict = "NEW (no persisted history)"
        elif missing:
            verdict = "*** MISSING READER: " + ",".join(sorted(missing))
        elif silent:
            verdict = "*** SERIALIZER CHANGED WITHOUT UID BUMP"
        else:
            verdict = "OK"

        # '***' verdicts are problems (fail the audit); a stable UID-less class is a non-blocking note.
        if verdict.startswith("***"):
            findings.append((cls, reg["configurer"], verdict, prev_uid, fork_uid, cur_uid, sorted(keys)))
        elif verdict.startswith("no explicit") or verdict.startswith("unresolved source"):
            notes.append((cls, reg["configurer"], verdict, prev_uid, fork_uid, cur_uid, sorted(keys)))

        def f(x):
            return x if x else "-"
        print(f"{cls:<52} {reg['configurer']:<34} {f(prev_uid):>21} {f(fork_uid):>21} {f(cur_uid):>21}  {verdict}")

    # multi-configurer coverage: a bumped class registered in >1 configurer must carry the
    # required readers in EVERY registration (Kryo last-write-wins can override a lone reader).
    for cls, rlist in by_class.items():
        if len(rlist) < 2:
            continue
        path, _ = resolve_path(cls, rlist[0]["explicit"], rlist[0]["wildcards"], paths, idx)
        prev_uid, prev_ex = uid_at(path, prev, repo)
        cur_uid, _ = uid_at(path, None, repo)
        if not (prev_ex and prev_uid and cur_uid and prev_uid != cur_uid):
            continue
        for reg in rlist:
            if prev_uid not in set(reg["bwc"]):
                msg = (cls, reg["configurer"],
                       f"*** MULTI-CONFIGURER: reader for prev UID {prev_uid} absent here but class is bumped",
                       prev_uid, None, cur_uid, sorted(set(reg["bwc"])))
                if not any(m[0] == cls and m[1] == reg["configurer"] for m in findings):
                    findings.append(msg)

    print("\n\n===== FINDINGS =====")
    if not findings and not unparsed:
        print("none — every registered class that changed since the previous release is bumped "
              "exactly once and carries the required BWC readers in every configurer.")
    for cf, line, what in sorted(unparsed):
        print(f"\n{cf}:{line}")
        print(f"  *** UNPARSED: {what}; verify by hand")
    for cls, cf, verdict, p, fk, c, keys in findings:
        print(f"\n{cls}  [{cf}]")
        print(f"  prev={p} fork={fk} cur={c}")
        print(f"  registered BWC keys here: {keys}")
        print(f"  {verdict}")

    if notes:
        print("\n----- NOTES (no serialVersionUID found; unchanged — verify not format-versioned) -----")
        for cls, cf, _verdict, _p, _fk, _c, _keys in notes:
            print(f"  {cls}  [{cf}]")
    return 1 if findings or unparsed else 0


if __name__ == "__main__":
    sys.exit(main())
