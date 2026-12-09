#!/usr/bin/env bash
# shift-left CVE gate: the ONE load/init script for its configuration (Ali's standing rule, 9 Dec 2026).
# Every variable has its default here; export a value before sourcing to override it.
# Validation: shiftleft.py config (fails closed, non-zero on any invalid value). Source it; never hardcode these elsewhere.
export SHIFT_LEFT_TOOLS_DIR="${SHIFT_LEFT_TOOLS_DIR:-$HOME/.cache/shift-left/bin}"
: "${SHIFT_LEFT_DEP_BLOCK:=CRITICAL,HIGH}"; export SHIFT_LEFT_DEP_BLOCK
: "${SHIFT_LEFT_IMAGE_BLOCK:=CRITICAL}"; export SHIFT_LEFT_IMAGE_BLOCK
: "${SHIFT_LEFT_K8S_BLOCK:=CRITICAL}"; export SHIFT_LEFT_K8S_BLOCK
: "${SHIFT_LEFT_CODE_BLOCK:=CRITICAL}"; export SHIFT_LEFT_CODE_BLOCK
: "${SHIFT_LEFT_AGENT_CONFIG_BLOCK:=CRITICAL,HIGH}"; export SHIFT_LEFT_AGENT_CONFIG_BLOCK
: "${SHIFT_LEFT_BASELINE:=.security/cve-baseline.json}"; export SHIFT_LEFT_BASELINE
: "${SHIFT_LEFT_OSV_DB:=~/.cache/shift-left/osv-db}"; export SHIFT_LEFT_OSV_DB
: "${SHIFT_LEFT_TIMEOUT:=60}"; export SHIFT_LEFT_TIMEOUT
: "${SHIFT_LEFT_OSV_RESOLVE:=false}"; export SHIFT_LEFT_OSV_RESOLVE
: "${SHIFT_LEFT_IMAGES:=app=.:Dockerfile}"; export SHIFT_LEFT_IMAGES
: "${SHIFT_LEFT_PREBUILD:=}"; export SHIFT_LEFT_PREBUILD
: "${SHIFT_LEFT_K8S_PATHS:=}"; export SHIFT_LEFT_K8S_PATHS
: "${SHIFT_LEFT_K8S_SCANNERS:=misconfig}"; export SHIFT_LEFT_K8S_SCANNERS
: "${SHIFT_LEFT_MAC_GUARD:=~/grok-handover/tools/mac_guard.sh}"; export SHIFT_LEFT_MAC_GUARD
: "${SHIFT_LEFT_TOOLS_DIR:=~/.cache/shift-left/bin}"; export SHIFT_LEFT_TOOLS_DIR
: "${SHIFT_LEFT_OSV_BIN:=osv-scanner}"; export SHIFT_LEFT_OSV_BIN
: "${SHIFT_LEFT_GITLEAKS_BIN:=gitleaks}"; export SHIFT_LEFT_GITLEAKS_BIN
: "${SHIFT_LEFT_TRIVY_BIN:=trivy}"; export SHIFT_LEFT_TRIVY_BIN
: "${SHIFT_LEFT_KIND_BIN:=kind}"; export SHIFT_LEFT_KIND_BIN
: "${SHIFT_LEFT_KUBECTL_BIN:=kubectl}"; export SHIFT_LEFT_KUBECTL_BIN
: "${SHIFT_LEFT_HELM_BIN:=helm}"; export SHIFT_LEFT_HELM_BIN
: "${SHIFT_LEFT_KOMPOSE_BIN:=kompose}"; export SHIFT_LEFT_KOMPOSE_BIN
: "${SHIFT_LEFT_DOCKER_BIN:=docker}"; export SHIFT_LEFT_DOCKER_BIN
: "${SHIFT_LEFT_FOXGUARD_BIN:=foxguard}"; export SHIFT_LEFT_FOXGUARD_BIN
: "${SHIFT_LEFT_ZEROSEC_BIN:=0security}"; export SHIFT_LEFT_ZEROSEC_BIN
export PATH="$SHIFT_LEFT_TOOLS_DIR:$PATH"
_sl_dir="$(git rev-parse --show-toplevel 2>/dev/null || pwd)/scripts/security"   # shell-agnostic (bash in CI/hooks, zsh on the Mac)
python3 "$_sl_dir/shiftleft.py" config >/dev/null || { echo "shift-left: invalid configuration" >&2; return 2 2>/dev/null || exit 2; }
