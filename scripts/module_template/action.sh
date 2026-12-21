#!/system/bin/sh
# action.sh — launch the Seiran app.
# (zram .ko loading is gone since the kernel builds zram/zsmalloc in;
#  this stub keeps the manager action button useful: it opens the app.)
am start --user 0 -n id.seiran.app/.MainActivity >/dev/null 2>&1 \
  || echo "!! Seiran app not installed"
exit 0
