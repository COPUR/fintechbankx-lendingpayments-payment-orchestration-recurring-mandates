#!/usr/bin/env python3
"""Shift-left CVE gate (Ali, 9 Dec 2026): find vulnerable dependencies, secrets, unpinned base images and risky k8s
objects BEFORE code leaves the Mac, at the PR, and before merge, instead of after a canary.

Stdlib only and Python >= 3.9, so the same file is vendored into every repo as scripts/security/shiftleft.py
(the orchestrator's rollout copies it byte-for-byte). Free tools only: osv-scanner (offline OSV DB, cached),
gitleaks, trivy, kind, kubectl, helm, foxguard and 0security free modes. No model, no paid API.

All configuration is read in ONE place, load_config(), with defaults and validation. Each repo sets its values in
scripts/security/shift-left-init.sh, which exports them and calls `shiftleft.py config` to validate.

Exit codes of the CLI: 0 pass/skipped, 1 blocked, 2 error (fail closed)."""
from __future__ import annotations
import argparse, json, os, pathlib, re, shlex, shutil, subprocess, sys, tempfile, time, uuid

SEV_ORDER = ("CRITICAL", "HIGH", "MEDIUM", "LOW", "UNKNOWN")
VALID_BLOCK = ("CRITICAL", "HIGH", "MEDIUM", "LOW")
DEFAULTS = {
    "SHIFT_LEFT_DEP_BLOCK": "CRITICAL,HIGH",      # dependency advisories (pre-add, pre-push, PR)
    "SHIFT_LEFT_IMAGE_BLOCK": "CRITICAL",         # trivy image findings on the built image
    "SHIFT_LEFT_K8S_BLOCK": "CRITICAL",           # trivy k8s findings in the ephemeral kind cluster
    "SHIFT_LEFT_CODE_BLOCK": "CRITICAL",          # foxguard code findings (high is recorded only, Ali 9 Dec 06:15)
    "SHIFT_LEFT_AGENT_CONFIG_BLOCK": "CRITICAL,HIGH",
    "SHIFT_LEFT_BASELINE": ".security/cve-baseline.json",
    "SHIFT_LEFT_OSV_DB": "~/.cache/shift-left/osv-db",
    "SHIFT_LEFT_TIMEOUT": "60",
    "SHIFT_LEFT_OSV_RESOLVE": "false",            # true = resolve pom.xml transitives over the network (slow); images cover jars
    "SHIFT_LEFT_IMAGES": "",                      # "name=context:dockerfile;name2=ctx:file"
    "SHIFT_LEFT_PREBUILD": "",                    # command run before image builds (e.g. a bootJar), empty = none
    "SHIFT_LEFT_K8S_PATHS": "",                   # comma-separated dirs; empty = whole repo
    "SHIFT_LEFT_K8S_SCANNERS": "misconfig",       # misconfig[,vuln] (vuln pulls every image: heavy)
    "SHIFT_LEFT_MAC_GUARD": "~/grok-handover/tools/mac_guard.sh",
    "SHIFT_LEFT_TOOLS_DIR": "~/.cache/shift-left/bin",  # pinned CI scanners (install-tools.sh)
    "SHIFT_LEFT_OSV_BIN": "osv-scanner", "SHIFT_LEFT_GITLEAKS_BIN": "gitleaks", "SHIFT_LEFT_TRIVY_BIN": "trivy",
    "SHIFT_LEFT_KIND_BIN": "kind", "SHIFT_LEFT_KUBECTL_BIN": "kubectl", "SHIFT_LEFT_HELM_BIN": "helm",
    "SHIFT_LEFT_KOMPOSE_BIN": "kompose", "SHIFT_LEFT_DOCKER_BIN": "docker",
    "SHIFT_LEFT_FOXGUARD_BIN": "foxguard", "SHIFT_LEFT_ZEROSEC_BIN": "0security",
}
SKIP_DIRS = {".git", "node_modules", "vendor", "build", "dist", "target", ".gradle", ".venv", "venv", "__pycache__",
             ".next", "coverage", "out", ".idea", ".terraform"}
LOCKFILES = {"package-lock.json", "npm-shrinkwrap.json", "yarn.lock", "pnpm-lock.yaml", "requirements.txt", "poetry.lock",
             "Pipfile.lock", "uv.lock", "pdm.lock", "go.mod", "Cargo.lock", "gradle.lockfile", "pom.xml", "composer.lock",
             "Gemfile.lock", "mix.lock", "pubspec.lock", "packages.lock.json"}
MINIMAL = re.compile(r"(distroless|chainguard|wolfi|scratch|alpine|-slim|slim-|ubi-minimal|ubi-micro|busybox|static)", re.I)
_MASK = [re.compile(r"github_pat_[A-Za-z0-9_]{20,}"), re.compile(r"gh[pousr]_[A-Za-z0-9]{20,}"), re.compile(r"AKIA[0-9A-Z]{16}"),
         re.compile(r"(?i)((?:password|passwd|secret|token|api[_-]?key)\s*[=:]\s*)\S+")]


class ConfigError(ValueError):
    pass


class ScanError(RuntimeError):
    pass


def mask(text) -> str:
    text = str(text)
    for p in _MASK:
        text = p.sub(lambda m: (m.group(1) if m.lastindex else "") + "***MASKED***", text)
    return text


# ---------------------------------------------------------------- config (single loader)
def _sevs(name, raw):
    vals = tuple(v.strip().upper() for v in raw.split(",") if v.strip())
    if not vals or any(v not in VALID_BLOCK for v in vals):
        raise ConfigError(f"{name} must be a comma list of {VALID_BLOCK}, got {raw!r}")
    return vals


def load_config(env=None) -> dict:
    env = os.environ if env is None else env
    v = {k: env.get(k, d) for k, d in DEFAULTS.items()}
    try:
        timeout = int(v["SHIFT_LEFT_TIMEOUT"])
    except ValueError:
        raise ConfigError("SHIFT_LEFT_TIMEOUT must be an integer (seconds)")
    if not 1 <= timeout <= 3600:
        raise ConfigError("SHIFT_LEFT_TIMEOUT must be within 1..3600")
    resolve = v["SHIFT_LEFT_OSV_RESOLVE"].strip().lower()
    if resolve not in ("true", "false"):
        raise ConfigError("SHIFT_LEFT_OSV_RESOLVE must be true or false")
    images = []
    for item in [x.strip() for x in v["SHIFT_LEFT_IMAGES"].split(";") if x.strip()]:
        m = re.fullmatch(r"([A-Za-z0-9._-]+)=([^:]+):(.+)", item)
        if not m:
            raise ConfigError(f"SHIFT_LEFT_IMAGES entry must be name=context:dockerfile, got {item!r}")
        images.append({"name": m.group(1), "context": m.group(2), "dockerfile": m.group(3)})
    scanners = tuple(s.strip() for s in v["SHIFT_LEFT_K8S_SCANNERS"].split(",") if s.strip())
    if not scanners or any(s not in ("misconfig", "vuln") for s in scanners):
        raise ConfigError("SHIFT_LEFT_K8S_SCANNERS must be misconfig and/or vuln")
    bins = {k[len("SHIFT_LEFT_"):-len("_BIN")].lower(): v[k] for k in DEFAULTS if k.endswith("_BIN")}
    prebuild = v["SHIFT_LEFT_PREBUILD"].strip()
    prebuild_argv = []
    if prebuild:
        try:
            prebuild_argv = validate_argv(shlex.split(prebuild))
        except (TypeError, ValueError) as e:
            raise ConfigError(f"SHIFT_LEFT_PREBUILD is not an allowed argv command: {e}")
    return {"dep_block": _sevs("SHIFT_LEFT_DEP_BLOCK", v["SHIFT_LEFT_DEP_BLOCK"]),
            "image_block": _sevs("SHIFT_LEFT_IMAGE_BLOCK", v["SHIFT_LEFT_IMAGE_BLOCK"]),
            "k8s_block": _sevs("SHIFT_LEFT_K8S_BLOCK", v["SHIFT_LEFT_K8S_BLOCK"]),
            "code_block": _sevs("SHIFT_LEFT_CODE_BLOCK", v["SHIFT_LEFT_CODE_BLOCK"]),
            "agent_config_block": _sevs("SHIFT_LEFT_AGENT_CONFIG_BLOCK", v["SHIFT_LEFT_AGENT_CONFIG_BLOCK"]),
            "baseline": v["SHIFT_LEFT_BASELINE"], "osv_resolve": resolve == "true", "osv_db": os.path.expanduser(v["SHIFT_LEFT_OSV_DB"]), "timeout": timeout,
            "images": images, "prebuild": prebuild, "prebuild_argv": prebuild_argv, "k8s_paths": [p.strip() for p in v["SHIFT_LEFT_K8S_PATHS"].split(",") if p.strip()],
            "k8s_scanners": scanners, "tools_dir": os.path.expanduser(v["SHIFT_LEFT_TOOLS_DIR"]), "mac_guard": os.path.expanduser(v["SHIFT_LEFT_MAC_GUARD"]), "bins": bins}


# ---------------------------------------------------------------- runners
SHELL_INTERPRETERS = frozenset({"sh", "bash", "zsh", "dash", "ksh", "csh", "tcsh", "fish", "ash", "busybox", "env", "xargs",
                               "eval", "cmd", "cmd.exe", "powershell", "powershell.exe", "pwsh"})


def validate_argv(cmd) -> list:
    """Command-injection guard (Ali, 9 Dec 2026): only a non-empty argv list of str, no NUL/newline in the program,
    and never a shell interpreter or a launcher that runs one (env, xargs). Arguments are passed literally."""
    if not isinstance(cmd, list) or not cmd or not all(isinstance(x, str) for x in cmd):
        raise TypeError("command must be a non-empty argv list of str")
    prog = cmd[0]
    if not prog.strip() or "\x00" in prog or "\n" in prog or any(ch.isspace() for ch in prog):
        raise ValueError("program must be a single executable path")
    if any("\x00" in a for a in cmd[1:]):
        raise ValueError("arguments must not contain NUL")
    if os.path.basename(prog).lower() in SHELL_INTERPRETERS:
        raise ValueError(f"shell interpreters and launchers are not allowed: {os.path.basename(prog)}")
    return list(cmd)


def _default_run(cmd, env=None, cwd=None, timeout=None, input=None):
    """argv list only, never a shell: validated argv goes to Popen(args=[exe, *args], shell=False)."""
    argv = validate_argv(cmd)
    exe, *args = argv
    proc = subprocess.Popen(args=[exe, *args], executable=exe, shell=False, text=True, env=env, cwd=cwd,
                            stdin=subprocess.PIPE if input is not None else None,
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    try:
        out, err = proc.communicate(input=input, timeout=timeout)
    except subprocess.TimeoutExpired:
        proc.kill()
        proc.communicate()
        raise
    return proc.returncode, out, err


def _default_guard(c) -> dict:
    """mac_guard on Ali's Mac; CI runners have no guard file, so the gate runs there."""
    if not os.path.exists(c["mac_guard"]):
        return {"ok": True, "reason": "no mac_guard on this host"}
    rc, out, _ = _default_run([c["mac_guard"]], timeout=60)
    try:
        return json.loads(out.strip().splitlines()[-1])
    except Exception:
        return {"ok": rc == 0, "reason": "unparsed"}


# ---------------------------------------------------------------- severities, findings, baseline
def severity_from_score(score) -> str:
    try:
        s = float(score)
    except (TypeError, ValueError):
        return "UNKNOWN"
    return "CRITICAL" if s >= 9 else "HIGH" if s >= 7 else "MEDIUM" if s >= 4 else "LOW" if s > 0 else "UNKNOWN"


def _norm_sev(s) -> str:
    s = str(s or "").upper()
    return {"MODERATE": "MEDIUM"}.get(s, s) if s in SEV_ORDER + ("MODERATE",) else "UNKNOWN"


def _worst(sevs) -> str:
    sevs = list(sevs)
    return min(sevs, key=SEV_ORDER.index) if sevs else "UNKNOWN"


def parse_osv(text: str) -> list:
    if not text.strip():
        return []
    try:
        doc = json.loads(text)
    except json.JSONDecodeError as e:
        raise ValueError(f"not osv-scanner JSON: {e}")
    out = []
    for res in doc.get("results") or []:
        src = os.path.basename((res.get("source") or {}).get("path", ""))
        for p in res.get("packages") or []:
            pk = p["package"]
            dbsev = {v["id"]: _norm_sev((v.get("database_specific") or {}).get("severity")) for v in p.get("vulnerabilities") or []}
            for grp in p.get("groups") or []:
                ids = sorted(grp["ids"])
                sev = severity_from_score(grp.get("max_severity"))
                if sev == "UNKNOWN":
                    sev = _worst(dbsev[i] for i in ids if i in dbsev)
                main = next((i for i in ids if i.startswith("GHSA-")), ids[0])
                out.append({"key": f"osv:{pk['ecosystem']}/{pk['name']}@{pk['version']}|{main}", "id": main, "ids": ids,
                            "package": pk["name"], "version": pk["version"], "ecosystem": pk["ecosystem"], "severity": sev,
                            "source": src})
    return out


def evaluate(findings: list, block, baseline_keys) -> dict:
    known = [f for f in findings if f["key"] in baseline_keys]
    new = [f for f in findings if f["key"] not in baseline_keys]
    blocking = [f for f in new if f["severity"] in block]
    recorded = [f for f in new if f["severity"] not in block]
    return {"verdict": "block" if blocking else "pass", "blocking": blocking, "known": known, "recorded": recorded}


def load_baseline(path) -> set:
    p = pathlib.Path(path)
    if not p.exists():
        return set()
    return {e["key"] for e in json.loads(p.read_text()).get("entries", [])}


def write_baseline(path, findings: list, note: str) -> int:
    """Existing findings are LISTED (new ones still block); merging never drops an earlier entry."""
    p = pathlib.Path(path)
    old = json.loads(p.read_text())["entries"] if p.exists() else []
    entries = {e["key"]: e for e in old}
    for f in findings:
        entries.setdefault(f["key"], {"key": f["key"], "severity": f.get("severity", "UNKNOWN")})
    rows = sorted(entries.values(), key=lambda e: (SEV_ORDER.index(e["severity"]) if e["severity"] in SEV_ORDER else 9, e["key"]))
    counts = {}
    for e in rows:
        counts[e["severity"]] = counts.get(e["severity"], 0) + 1
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps({"version": 1, "note": note, "generated": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
                             "policy": "listed findings are known debt; anything NOT listed blocks at its threshold",
                             "counts": counts, "entries": rows}, indent=1) + "\n")
    return len(rows)


# ---------------------------------------------------------------- dependencies (osv-scanner)
def _walk(root):
    root = pathlib.Path(root)
    for dp, dns, fns in os.walk(root):
        dns[:] = sorted(d for d in dns if d not in SKIP_DIRS)
        for f in sorted(fns):
            yield pathlib.Path(dp, f).relative_to(root).as_posix(), f


def find_lockfiles(root) -> list:
    return sorted(rel for rel, f in _walk(root) if f in LOCKFILES)


def osv_scan(root, paths: list, c: dict, run=None) -> list:
    if not paths:
        return []
    run = run or _default_run
    os.makedirs(c["osv_db"], exist_ok=True)
    cmd = [c["bins"]["osv"], "scan", "source", "--offline-vulnerabilities", "--download-offline-databases", "--format", "json"]
    if not c["osv_resolve"]:
        cmd.append("--no-resolve")
    for p in paths:
        cmd += ["-L", p]
    env = {**os.environ, "OSV_SCANNER_LOCAL_DB_CACHE_DIRECTORY": c["osv_db"]}
    rc, out, err = run(cmd, env=env, cwd=str(root), timeout=c["timeout"] * 5)
    if rc == 128:          # osv-scanner: no packages found
        return []
    if rc not in (0, 1):
        raise ScanError(f"osv-scanner rc={rc}: {mask(err[-300:])}")
    return parse_osv(out)


def lockfile_for(ecosystem: str, name: str, version: str):
    eco = ecosystem.lower()
    if not name or not version:
        raise ValueError("package name and version are required")
    if eco == "npm":
        doc = {"name": "precheck", "version": "0.0.0", "lockfileVersion": 3, "requires": True,
               "packages": {"": {"name": "precheck", "version": "0.0.0", "dependencies": {name: version}},
                            f"node_modules/{name}": {"version": version}}}
        return "package-lock.json", json.dumps(doc, indent=1)
    if eco in ("pypi", "pip", "python"):
        return "requirements.txt", f"{name}=={version}\n"
    if eco in ("go", "golang"):
        v = version if version.startswith("v") else "v" + version
        return "go.mod", f"module precheck\n\ngo 1.22\n\nrequire {name} {v}\n"
    if eco in ("maven", "gradle"):
        if ":" not in name:
            raise ValueError("maven packages are group:artifact")
        return "gradle.lockfile", f"{name}:{version}=compileClasspath,runtimeClasspath\nempty=\n"
    if eco in ("cargo", "crates.io", "rust"):
        return "Cargo.lock", (f'version = 3\n\n[[package]]\nname = "{name}"\nversion = "{version}"\n'
                              'source = "registry+https://github.com/rust-lang/crates.io-index"\n')
    raise ValueError(f"unsupported ecosystem {ecosystem!r} (npm, PyPI, Go, Maven, cargo)")


def precheck(ecosystem: str, name: str, version: str, c: dict, run=None) -> dict:
    """Step 1: run BEFORE a chief adds a dependency. Known HIGH/CRITICAL advisory = do not add it."""
    fname, body = lockfile_for(ecosystem, name, version)
    with tempfile.TemporaryDirectory(prefix="sl-pre-") as d:
        pathlib.Path(d, fname).write_text(body)
        ev = evaluate(osv_scan(d, [fname], c, run), c["dep_block"], set())
    return {"package": f"{ecosystem}:{name}@{version}", **ev}


# ---------------------------------------------------------------- secrets + pre-push
def gitleaks_range(repo, rng: str, c: dict, run=None) -> dict:
    run = run or _default_run
    with tempfile.TemporaryDirectory(prefix="sl-gl-") as d:
        rep = os.path.join(d, "r.json")
        cmd = [c["bins"]["gitleaks"], "git", "--log-opts", rng, "--redact", "--no-banner", "--exit-code", "2",
               "--report-format", "json", "--report-path", rep, str(repo)]
        rc, _, err = run(cmd, timeout=c["timeout"] * 2)
        if rc == 0:
            return {"leaks": 0, "rules": []}
        if rc != 2:
            raise ScanError(f"gitleaks rc={rc}: {mask(err[-300:])}")
        leaks = json.loads(pathlib.Path(rep).read_text() or "[]")
    return {"leaks": len(leaks), "rules": [f"{x.get('RuleID')}@{x.get('File')}" for x in leaks]}


def parse_prepush(stdin_text: str) -> list:
    zero = "0" * 40
    out = []
    for line in stdin_text.splitlines():
        parts = line.split()
        if len(parts) != 4 or parts[1] == zero:
            continue
        out.append(f"{parts[1]} --not --remotes" if parts[3] == zero else f"{parts[3]}..{parts[1]}")
    return out


def parse_pushes(stdin_text: str) -> list:
    """(remote_sha or None for a new branch, local_sha) per pushed ref; deletions are skipped."""
    zero = "0" * 40
    out = []
    for line in stdin_text.splitlines():
        parts = line.split()
        if len(parts) == 4 and parts[1] != zero:
            out.append((None if parts[3] == zero else parts[3], parts[1]))
    return out


def _git_out(repo, *args):
    r = subprocess.run(["git", "-C", str(repo), *args], text=True, capture_output=True)
    return r.stdout.strip() if r.returncode == 0 else None


def _push_base(repo, remote_sha, local_sha):
    if remote_sha and _git_out(repo, "cat-file", "-e", remote_sha + "^{commit}") is not None:
        return remote_sha
    for ref in ("refs/remotes/origin/HEAD", "refs/remotes/origin/main", "refs/remotes/origin/master"):
        mb = _git_out(repo, "merge-base", local_sha, ref)
        if mb:
            return mb
    return None


def _lock_findings_at(repo, rev, paths, c, run):
    with tempfile.TemporaryDirectory(prefix="sl-rev-") as d:
        present = []
        for p in paths:
            body = _git_out(repo, "show", f"{rev}:{p}")
            if body is None:
                continue
            dest = pathlib.Path(d, p); dest.parent.mkdir(parents=True, exist_ok=True); dest.write_text(body + "\n")
            present.append(p)
        return osv_scan(d, present, c, run)


def _introduced(repo, pushes, c, run):
    """Findings the pushed commits INTRODUCE in lockfiles they change; None = cannot diff (scan the tree instead)."""
    found = {}
    for remote_sha, local_sha in pushes:
        base = _push_base(repo, remote_sha, local_sha)
        names = _git_out(repo, "diff", "--name-only", base, local_sha) if base else None
        if names is None:
            return None
        changed = [n for n in names.splitlines() if os.path.basename(n) in LOCKFILES
                   and not set(pathlib.PurePosixPath(n).parts) & SKIP_DIRS]
        if not changed:
            continue
        before = {f["key"] for f in _lock_findings_at(repo, base, changed, c, run)}
        for f in _lock_findings_at(repo, local_sha, changed, c, run):
            if f["key"] not in before:
                found[f["key"]] = f
    return list(found.values())


def prepush(repo, stdin_text: str, c: dict, run=None) -> dict:
    """Step 2: git pre-push hook. Blocks on any secret in outgoing commits or a NEW HIGH/CRITICAL advisory that the
    pushed commits introduce in a lockfile (advisories already on the remote are not this push's; the baseline lists them)."""
    t0 = time.time()
    repo = pathlib.Path(repo)
    secrets = []
    for rng in parse_prepush(stdin_text):
        secrets += gitleaks_range(repo, rng, c, run)["rules"]
    pushes = parse_pushes(stdin_text)
    intro = _introduced(repo, pushes, c, run) if pushes else None
    mode = "introduced-by-push" if intro is not None else "worktree-vs-baseline"
    if intro is None:
        intro = osv_scan(repo, find_lockfiles(repo), c, run)
    deps = evaluate(intro, c["dep_block"], load_baseline(repo / c["baseline"]))
    reasons = []
    if secrets:
        reasons.append(f"secrets in outgoing commits: {len(secrets)} ({', '.join(secrets[:5])})")
    if deps["blocking"]:
        reasons.append(f"new HIGH/CRITICAL dependency advisories: {len(deps['blocking'])}")
    return {"verdict": "block" if reasons else "pass", "secrets": len(secrets), "deps": deps, "dep_mode": mode,
            "reasons": reasons, "elapsed_s": round(time.time() - t0, 2)}


# ---------------------------------------------------------------- base images
def dockerfile_bases(text: str) -> list:
    args, stages, out = {}, set(), []
    for n, raw in enumerate(text.splitlines(), 1):
        line = raw.strip()
        m = re.match(r"(?i)^ARG\s+([A-Za-z_][A-Za-z0-9_]*)(?:=(\S+))?", line)
        if m:
            args.setdefault(m.group(1), (m.group(2) or "").strip("\"'"))
            continue
        m = re.match(r"(?i)^FROM\s+(.*)$", line)
        if not m:
            continue
        toks = [t for t in m.group(1).split() if not t.startswith("--")]
        image = re.sub(r"\$\{?([A-Za-z_][A-Za-z0-9_]*)\}?", lambda x: args.get(x.group(1), x.group(0)), toks[0])
        if len(toks) >= 3 and toks[1].lower() == "as":
            stages.add(toks[2])
        if image in stages and image != toks[2 if len(toks) >= 3 else 0]:
            continue
        if image.lower() == "scratch":
            out.append({"line": n, "image": "scratch", "pinned": True, "minimal": True})
            continue
        out.append({"line": n, "image": image, "pinned": "@sha256:" in image, "minimal": bool(MINIMAL.search(image))})
    return out


def find_dockerfiles(root) -> list:
    return sorted(rel for rel, f in _walk(root) if f == "Dockerfile" or f.startswith("Dockerfile.") or f.endswith(".Dockerfile"))


def check_images(root, baseline: set) -> dict:
    root = pathlib.Path(root)
    files = find_dockerfiles(root)
    unpinned, nonmin = [], []
    for rel in files:
        for b in dockerfile_bases((root / rel).read_text(errors="replace")):
            if not b["pinned"]:
                unpinned.append(f"unpinned:{rel}:{b['image']}")
            if not b["minimal"]:
                nonmin.append(f"{rel}:{b['image']}")
    new = [k for k in unpinned if k not in baseline]
    return {"verdict": "block" if new else "pass", "dockerfiles": files, "unpinned_new": new,
            "unpinned_known": [k for k in unpinned if k in baseline], "non_minimal": nonmin}


# ---------------------------------------------------------------- trivy (image, sbom, k8s)
def parse_trivy(text: str) -> list:
    if not text.strip():
        return []
    doc = json.loads(text)
    if not isinstance(doc, dict):
        raise ValueError("not a trivy JSON report")
    groups = [("", r) for r in doc.get("Results") or []]
    for res in doc.get("Resources") or []:
        pre = f"{res.get('Namespace', '')}/{res.get('Kind', '')}/{res.get('Name', '')}"
        groups += [(pre, r) for r in res.get("Results") or []]
    out = []
    for pre, r in groups:
        for m in r.get("Misconfigurations") or []:
            if m.get("Status", "FAIL") == "FAIL":
                out.append({"key": f"misconfig:{pre or r.get('Target', '')}|{m['ID']}", "id": m["ID"], "severity": _norm_sev(m.get("Severity"))})
        for v in r.get("Vulnerabilities") or []:
            out.append({"key": f"trivy:{v['PkgName']}@{v.get('InstalledVersion', '')}|{v['VulnerabilityID']}", "id": v["VulnerabilityID"],
                        "package": v["PkgName"], "version": v.get("InstalledVersion", ""), "severity": _norm_sev(v.get("Severity"))})
    return out


def _sev_count(fs, s):
    return sum(f["severity"] == s for f in fs)


def image_scan(root, c: dict, baseline: set, out_dir, run=None) -> dict:
    """Step 3: build each configured image, `trivy image` it (CRITICAL blocks), and write a CycloneDX SBOM artifact."""
    run = run or _default_run
    if not c["images"]:
        return {"verdict": "skipped", "reason": "SHIFT_LEFT_IMAGES is empty", "images": [], "sboms": []}
    out_dir = pathlib.Path(out_dir); out_dir.mkdir(parents=True, exist_ok=True)
    res, sboms, blocking = [], [], []
    pre = "none"
    if c["prebuild"]:
        rc, _, err = run(list(c["prebuild_argv"]), cwd=str(root), timeout=c["timeout"] * 30)
        if rc != 0:
            raise ScanError(f"prebuild rc={rc}: {mask(err[-300:])}")
        pre = "ok"
    for im in c["images"]:
        tag = f"shift-left-scan/{im['name']}:local"
        rc, _, err = run([c["bins"]["docker"], "build", "-q", "-t", tag, "-f", str(pathlib.Path(root, im["dockerfile"])),
                          str(pathlib.Path(root, im["context"]))], timeout=c["timeout"] * 30)
        if rc != 0:
            raise ScanError(f"docker build {im['name']} rc={rc}: {mask(err[-300:])}")
        rc, out, err = run([c["bins"]["trivy"], "image", "--quiet", "--format", "json", "--scanners", "vuln", tag], timeout=c["timeout"] * 15)
        if rc != 0:
            raise ScanError(f"trivy image {im['name']} rc={rc}: {mask(err[-300:])}")
        fs = parse_trivy(out)
        ev = evaluate(fs, c["image_block"], baseline)
        blocking += ev["blocking"]
        sb = out_dir / f"{im['name']}.cdx.json"
        run([c["bins"]["trivy"], "image", "--quiet", "--format", "cyclonedx", "--output", str(sb), tag], timeout=c["timeout"] * 15)
        sboms.append(str(sb))
        run([c["bins"]["docker"], "image", "rm", "-f", tag], timeout=120)   # keep runner/Mac disks free
        res.append({"name": im["name"], "critical": _sev_count(fs, "CRITICAL"), "high": _sev_count(fs, "HIGH"),
                    "new_blocking": [f["key"] for f in ev["blocking"]], "findings": fs})
    return {"verdict": "block" if blocking else "pass", "prebuild": pre, "images": res, "sboms": sboms}


# ---------------------------------------------------------------- 0security free modes in CI
def zerosec_diff(root, base: str, c: dict, baseline: set, run=None, out_dir=None) -> dict:
    run = run or _default_run
    rc, out, err = run([c["bins"]["foxguard"], "diff", base, ".", "--format", "json"], cwd=str(root), timeout=c["timeout"] * 10)
    if rc not in (0, 1):
        raise ScanError(f"foxguard rc={rc}: {mask(err[-300:])}")
    fs = [{"key": f"foxguard:{x.get('rule_id')}@{str(x.get('file', '')).lstrip('./')}", "severity": _norm_sev(x.get("severity")),
           "line": x.get("line")} for x in json.loads(out or "{}").get("findings", [])]
    rc, out, err = run([c["bins"]["zerosec"], "sbom", "agent-config", ".", "--format", "json"], cwd=str(root), timeout=c["timeout"] * 5)
    if rc not in (0, 1):
        raise ScanError(f"0security agent-config rc={rc}: {mask(err[-300:])}")
    ac = [{"key": f"agent-config:{x.get('ruleId')}@{x.get('file')}", "severity": _norm_sev(x.get("severity"))}
          for x in json.loads(out or "{}").get("findings", [])]
    e1, e2 = evaluate(fs, c["code_block"], baseline), evaluate(ac, c["agent_config_block"], baseline)
    blocking = e1["blocking"] + e2["blocking"]
    return {"verdict": "block" if blocking else "pass", "blocking": blocking, "recorded": e1["recorded"] + e2["recorded"],
            "known": e1["known"] + e2["known"]}


# ---------------------------------------------------------------- k8s: ephemeral kind cluster (step 4)
def k8s_inputs(root, c: dict) -> dict:
    root = pathlib.Path(root)
    roots = [root / p for p in c["k8s_paths"]] or [root]
    manifests, charts, compose = set(), set(), set()
    for base in roots:
        for rel, f in _walk(base):
            relr = (base / rel).relative_to(root).as_posix()
            if relr.startswith(".github/"):
                continue
            if f == "Chart.yaml":
                charts.add(str(pathlib.PurePosixPath(relr).parent))
            elif re.fullmatch(r"(docker-)?compose(\.[\w-]+)?\.ya?ml", f):
                compose.add(relr)
            elif f.endswith((".yaml", ".yml")):
                txt = (base / rel).read_text(errors="replace")
                if "{{" not in txt and re.search(r"(?m)^apiVersion:", txt) and re.search(r"(?m)^kind:", txt):
                    manifests.add(relr)
    manifests = {m for m in manifests if not any(m.startswith(ch + "/") for ch in charts)}
    return {"manifests": sorted(manifests), "charts": sorted(charts), "compose": sorted(compose) if not c["k8s_paths"] else []}


def _is_namespace(path) -> bool:
    return bool(re.search(r"(?m)^kind:\s*Namespace\s*$", pathlib.Path(path).read_text(errors="replace")))


def kind_gate(root, c: dict, run=None, guard=None, baseline=None) -> dict:
    """Bring up a throwaway kind cluster (own kubeconfig, never the user's), scan the EMPTY cluster first (kind's own
    objects = platform noise), apply the repo's manifests (namespaces first), rendered charts and converted compose,
    `trivy k8s` again and keep only what the repo added. ALWAYS tears the cluster down. Skips cleanly when the repo has
    no k8s inputs; defers when mac_guard refuses."""
    run = run or _default_run
    guard = guard or (lambda: _default_guard(c))
    root = pathlib.Path(root)
    inp = k8s_inputs(root, c)
    if not inp["manifests"] and not inp["charts"]:
        return {"state": "skipped", "reason": "no k8s manifests", **inp}
    g = guard()
    if not g.get("ok"):
        return {"state": "deferred", "guard": g, **inp}
    if baseline is None:
        baseline = load_baseline(root / c["baseline"])
    name = f"sl-{uuid.uuid4().hex[:8]}"
    ctx = f"kind-{name}"
    work = tempfile.mkdtemp(prefix="sl-k8s-")
    kc = os.path.join(work, "kubeconfig")
    kb = [c["bins"]["kubectl"], "--kubeconfig", kc, "--context", ctx]
    res = {"cluster": name, **inp, "applied": 0, "apply_failed": []}

    def apply(target, label, recursive=False):
        rc, _, err = run(kb + ["apply"] + (["-R"] if recursive else []) + ["-f", target], timeout=120)
        if rc == 0:
            res["applied"] += 1
        else:
            res["apply_failed"].append({"file": label, "error": mask(err.strip()[-200:])})

    def scan(tag):
        rep = os.path.join(work, f"trivy-k8s-{tag}.json")
        rc, _, err = run([c["bins"]["trivy"], "k8s", ctx, "--kubeconfig", kc, "--quiet", "--report", "all", "--format", "json",
                          "--output", rep, "--scanners", ",".join(c["k8s_scanners"]), "--disable-node-collector"],
                         timeout=c["timeout"] * 20)
        if rc != 0 or not os.path.exists(rep):
            raise ScanError(f"trivy k8s ({tag}) rc={rc}: {mask(err[-300:])}")
        return parse_trivy(pathlib.Path(rep).read_text())
    try:
        rc, _, err = run([c["bins"]["kind"], "create", "cluster", "--name", name, "--kubeconfig", kc, "--wait", "180s"], timeout=600)
        if rc != 0:
            return {**res, "state": "error", "error": f"kind create rc={rc}: {mask(err[-300:])}"}
        platform = {f["key"] for f in scan("platform")}
        for m in sorted(inp["manifests"], key=lambda m: (not _is_namespace(root / m), m)):
            apply(str(root / m), m)
        for ch in inp["charts"]:
            od = os.path.join(work, "chart-" + ch.replace("/", "_"))
            rc, _, err = run([c["bins"]["helm"], "template", "shift-left", str(root / ch), "--output-dir", od], timeout=120)
            if rc == 0:
                apply(od, ch, recursive=True)
            else:
                res["apply_failed"].append({"file": ch, "error": mask(err.strip()[-200:])})
        if inp["compose"] and not shutil.which(c["bins"]["kompose"]):
            res["compose"] = "skipped: kompose not installed"
        elif inp["compose"]:
            for f in inp["compose"]:
                od = os.path.join(work, "compose-" + f.replace("/", "_"))
                if run([c["bins"]["kompose"], "convert", "-f", str(root / f), "-o", od + "/"], timeout=120)[0] == 0:
                    apply(od, f, recursive=True)
            res["compose"] = "converted"
        fs = [f for f in scan("repo") if f["key"] not in platform]
        ev = evaluate(fs, c["k8s_block"], baseline)
        return {**res, "state": "block" if ev["blocking"] else ("incomplete" if res["apply_failed"] else "pass"), "platform_findings": len(platform),
                "critical": _sev_count(fs, "CRITICAL"), "high": _sev_count(fs, "HIGH"),
                "new_blocking": [f["key"] for f in ev["blocking"]], "findings": fs}
    except ScanError as e:
        return {**res, "state": "error", "error": str(e)}
    finally:
        run([c["bins"]["kind"], "delete", "cluster", "--name", name, "--kubeconfig", kc], timeout=300)
        shutil.rmtree(work, ignore_errors=True)


# ---------------------------------------------------------------- CLI
def _emit(obj, code):
    print(mask(json.dumps(obj, indent=1, default=str)))
    return code


def _verdict_code(v):
    return 1 if v == "block" else 2 if v in ("error", "incomplete") else 0


def main(argv=None, run=None, env=None, guard=None) -> int:
    ap = argparse.ArgumentParser(prog="shiftleft", description=__doc__.splitlines()[0])
    sp = ap.add_subparsers(dest="cmd", required=True)
    sp.add_parser("config")
    p = sp.add_parser("precheck"); p.add_argument("ecosystem"); p.add_argument("name"); p.add_argument("version")
    for n in ("lockscan", "images", "kind-gate"):
        sp.add_parser(n).add_argument("root", nargs="?", default=".")
    p = sp.add_parser("secrets"); p.add_argument("root"); p.add_argument("range")
    sp.add_parser("prepush").add_argument("root", nargs="?", default=".")
    p = sp.add_parser("trivy-eval"); p.add_argument("file"); p.add_argument("--kind", choices=["image", "k8s"], required=True)
    p.add_argument("--root", default=".")
    p = sp.add_parser("image-scan"); p.add_argument("root", nargs="?", default="."); p.add_argument("--out", default="sbom")
    p = sp.add_parser("zerosec"); p.add_argument("root"); p.add_argument("base")
    p = sp.add_parser("baseline"); p.add_argument("root", nargs="?", default="."); p.add_argument("--note", required=True)
    p.add_argument("--trivy", action="append", default=[])
    a = ap.parse_args(argv)
    try:
        c = load_config(env)
        if a.cmd == "config":
            return _emit(c, 0)
        if a.cmd == "precheck":
            r = precheck(a.ecosystem, a.name, a.version, c, run)
            return _emit(r, _verdict_code(r["verdict"]))
        root = pathlib.Path(getattr(a, "root", "."))
        base = load_baseline(root / c["baseline"])
        if a.cmd == "lockscan":
            r = evaluate(osv_scan(root, find_lockfiles(root), c, run), c["dep_block"], base)
        elif a.cmd == "secrets":
            g = gitleaks_range(root, a.range, c, run)
            r = {**g, "verdict": "block" if g["leaks"] else "pass"}
        elif a.cmd == "prepush":
            r = prepush(root, sys.stdin.read(), c, run)
            if r["verdict"] == "block":
                keys = ", ".join(f["key"] for f in r["deps"]["blocking"][:5])
                print("shift-left pre-push BLOCKED: " + "; ".join(r["reasons"]) + (f" [{keys}]" if keys else "")
                      + ". Fix or upgrade; accepted debt goes in the baseline file via review, never by skipping the hook.", file=sys.stderr)
        elif a.cmd == "images":
            r = check_images(root, base)
        elif a.cmd == "trivy-eval":
            r = evaluate(parse_trivy(pathlib.Path(a.file).read_text()), c["image_block" if a.kind == "image" else "k8s_block"], base)
        elif a.cmd == "image-scan":
            r = image_scan(root, c, base, a.out, run)
        elif a.cmd == "zerosec":
            r = zerosec_diff(root, a.base, c, base, run)
        elif a.cmd == "kind-gate":
            r = kind_gate(root, c, run, guard, base)
        else:  # baseline
            fs = osv_scan(root, find_lockfiles(root), c, run)
            fs += [{"key": k, "severity": "POLICY"} for k in check_images(root, set())["unpinned_new"]]
            for t in a.trivy:
                fs += parse_trivy(pathlib.Path(t).read_text())
            n = write_baseline(root / c["baseline"], fs, a.note)
            return _emit({"baseline": str(root / c["baseline"]), "entries": n}, 0)
        return _emit(r, _verdict_code(r.get("verdict", r.get("state"))))
    except (ConfigError, ScanError, ValueError, OSError) as e:
        return _emit({"verdict": "error", "error": mask(str(e))}, 2)


if __name__ == "__main__":
    sys.exit(main())
