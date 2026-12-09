#!/usr/bin/env bash
# Install the pinned, sha256-verified free scanners used by the shift-left-cve gate on a Linux CI runner.
# Versions are part of the tool (bumped by PR), not repo configuration. Repo config lives in shift-left-init.sh.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "$here/shift-left-init.sh"
dir="$(eval echo "$SHIFT_LEFT_TOOLS_DIR")"; mkdir -p "$dir"
case "$(uname -m)" in x86_64|amd64) a=amd64;; aarch64|arm64) a=arm64;; *) echo "unsupported arch" >&2; exit 2;; esac
[ "$(uname -s)" = Linux ] || { echo "install-tools.sh is for Linux CI runners; on the Mac use brew" >&2; exit 0; }
fetch() { # url sha256 dest [tar-member]
  local tmp; tmp="$(mktemp)"
  curl -fsSL --retry 3 -o "$tmp" "$1"
  echo "$2  $tmp" | sha256sum -c - >/dev/null || { echo "checksum mismatch for $1" >&2; exit 2; }
  if [ -n "${4:-}" ]; then tar -xzf "$tmp" -C "$dir" "$4"; else install -m 0755 "$tmp" "$3"; fi
  rm -f "$tmp"
}
OSV=2.7.1; GL=8.30.1; TV=0.74.0; ZS=v0.49.0
if [ ! -x "$dir/osv-scanner" ]; then
  [ $a = amd64 ] && s=fb7dab19a8bd9bbe5c3189f09d4b7ee1820c9553a23bac202648a56efd2f6ee8 || s=983d22fbad9724514e3fcc6acc83b5fa64c5ffa6b0d9f510028f22c1b223ff81
  fetch "https://github.com/google/osv-scanner/releases/download/v$OSV/osv-scanner_linux_$a" $s "$dir/osv-scanner"
fi
if [ ! -x "$dir/gitleaks" ]; then
  [ $a = amd64 ] && { f=x64; s=551f6fc83ea457d62a0d98237cbad105af8d557003051f41f3e7ca7b3f2470eb; } || { f=arm64; s=e4a487ee7ccd7d3a7f7ec08657610aa3606637dab924210b3aee62570fb4b080; }
  fetch "https://github.com/gitleaks/gitleaks/releases/download/v$GL/gitleaks_${GL}_linux_$f.tar.gz" $s "" gitleaks
fi
if [ ! -x "$dir/trivy" ]; then
  [ $a = amd64 ] && { f=64bit; s=2ae6fe3ee734b7fdf11335663e18c75ea12dccc76062f09f164a3b0f8be4371a; } || { f=ARM64; s=b94ce1976bbf3c15b514b605ee88be7c6d94a29be2302847ff01cb794d47aad5; }
  fetch "https://github.com/aquasecurity/trivy/releases/download/v$TV/trivy_${TV}_Linux-$f.tar.gz" $s "" trivy
fi
if [ ! -x "$dir/foxguard" ]; then
  [ $a = amd64 ] && { f=x64; s=bd494f66708be513cc68ba66ac0a7a512d1e4dd073f3e6a307f2949162612eca; } || { f=arm64; s=151ccca370a4c720deafa483132048c2f09e635889473a39aa6913b62ae1f5a2; }
  fetch "https://github.com/0sec-labs/0security/releases/download/$ZS/foxguard-linux-$f" $s "$dir/foxguard"
fi
if [ ! -x "$dir/0security" ]; then
  [ $a = amd64 ] && { f=x64; s=33f07561b90ea56dbb7afe983fae28617bbd38cf5ff64da4fdcfeb6de212383c; } || { f=arm64; s=dd73f8050991e8e503c0b5a2301b0b0a605f0ae28a7a3ae8a740063ff7e40752; }
  fetch "https://github.com/0sec-labs/0security/releases/download/$ZS/0security-linux-$f" $s "$dir/0security"
fi
[ -n "${GITHUB_PATH:-}" ] && echo "$dir" >> "$GITHUB_PATH"
export PATH="$dir:$PATH"
osv-scanner --version | head -1; gitleaks version; trivy --version | head -1
