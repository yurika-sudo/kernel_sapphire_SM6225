#!/usr/bin/env bash
# pack-module.sh — build a per-variant KSU/Magisk module zip that carries
# the Seiran app + the two boot fixes that must run outside the app
# (thermal cpu_limits cold-cap lift, governor re-apply after the ROM's
# init.rc reset). zram/zsmalloc are built into the kernel since r278, so
# no .ko files ship here anymore.
#
# env: SOURCE_TYPE (e.g. oss-ksun), WORK_DIR, TEMPLATE_DIR (defaults to
# scripts/module_template relative to this script), OUT_ZIP (optional)
set -e

: "${SOURCE_TYPE:?}"
: "${WORK_DIR:?}"
: "${COMMIT_SHA:=unknown}"
: "${BUILD_NUM:=0}"
SHORT_SHA="${COMMIT_SHA:0:8}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TEMPLATE_DIR="${TEMPLATE_DIR:-$SCRIPT_DIR/module_template}"
STAGE_DIR="${WORK_DIR}/out/seiran-core"
OUT_ZIP="${OUT_ZIP:-${WORK_DIR}/out/seiran-core.zip}"

rm -rf "$STAGE_DIR"
mkdir -p "$STAGE_DIR"

# Copy template (carrier-only), substituting @VARIANT@/@COMMIT@/@BUILD_NUM@.
cp -r "$TEMPLATE_DIR"/. "$STAGE_DIR"/
mv "$STAGE_DIR/module.prop.template" "$STAGE_DIR/module.prop"
sed -i "s/@VARIANT@/${SOURCE_TYPE}/g; s/@COMMIT@/${SHORT_SHA}/g; s/@BUILD_NUM@/${BUILD_NUM}/g" "$STAGE_DIR/module.prop" "$STAGE_DIR/customize.sh"

chmod +x "$STAGE_DIR/customize.sh" "$STAGE_DIR/post-fs-data.sh" "$STAGE_DIR/action.sh"
[ -f "$STAGE_DIR/service.sh" ] && chmod +x "$STAGE_DIR/service.sh"

# Seiran app: goes in before signing so it is covered by the hash list
[ -f "${SEIRAN_APP_APK:-}" ] || { echo "[ERROR] SEIRAN_APP_APK not set or missing"; exit 1; }
mkdir -p "$STAGE_DIR/app"
cp "$SEIRAN_APP_APK" "$STAGE_DIR/app/seiran.apk"

bash "$(cd "$(dirname "$0")" && pwd)/signing/ci-sign.sh" "$STAGE_DIR"

rm -f "$OUT_ZIP"
(cd "$STAGE_DIR" && zip -r9 -q "$OUT_ZIP" . -x ".*")

echo "[OK] ${SOURCE_TYPE}: packaged $(basename "$OUT_ZIP") (app carrier, no .ko)"
