#!/system/bin/sh
# action.sh — launch the Seiran app.
# (dongle/wifi monitor-mode logic was removed Dec 13; Seiran Core
#  ships the kernel-side core only. This stub keeps the manager
#  action button useful: it opens the app.)
am start --user 0 -n id.seiran.app/.MainActivity >/dev/null 2>&1 \
  || echo "!! Seiran app not installed"
exit 0
