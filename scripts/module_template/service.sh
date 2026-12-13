#!/system/bin/sh
# service.sh — runs after boot_completed, overrides ROM init.rc governor reset
# Wait for boot_completed then sleep to outlast ROM's late-init governor reset
until [ "$(getprop sys.boot_completed)" = "1" ]; do
  sleep 2
done
sleep 3
# Atheros AR9271 — load driver chain (firmware at /vendor/firmware/htc_9271.fw)
MODDIR=${0%/*}
_SP=/data/adb/seiran
# Seiran Tune: saved pick if valid, else default
_pick() {
  _v=$(cat "$_SP/$1" 2>/dev/null)
  [ -n "$_v" ] && case " $(cat "$3" 2>/dev/null | tr -d '[]' | tr '\n' ' ') " in
    *" $_v "*) echo "$_v"; return;;
  esac
  echo "$2"
}
if [ -f "${MODDIR}/module/ath9k_htc.ko" ]; then
  insmod ${MODDIR}/module/mac80211.ko 2>/dev/null
  insmod ${MODDIR}/module/ath.ko 2>/dev/null
  insmod ${MODDIR}/module/ath9k_hw.ko 2>/dev/null
  insmod ${MODDIR}/module/ath9k_common.ko 2>/dev/null
  insmod ${MODDIR}/module/ath9k_htc.ko 2>/dev/null
fi
# Vorpal cpufreq governor — SM6225 has 2 fixed clusters (little: policy0, big: policy4)
_GV=$(_pick cpufreq vorpal /sys/devices/system/cpu/cpufreq/policy0/scaling_available_governors)
echo "$_GV" > /sys/devices/system/cpu/cpufreq/policy0/scaling_governor 2>/dev/null
echo "$_GV" > /sys/devices/system/cpu/cpufreq/policy4/scaling_governor 2>/dev/null

# Lift mi_thermal_interface's cold-state FREQ_QOS_MAX cap (root cause, Dec 13:
# OEM thermal engine writes a low default tier — big cluster stuck at 2400000
# vs cpuinfo 2803200 even cold; clamp is governor-independent PM QoS).
# This only lifts the COLD cap to the hardware max: the engine still re-limits
# via cpu_limits on real heat — that behavior is intentional and stays.
_L0MAX=$(cat /sys/devices/system/cpu/cpufreq/policy0/cpuinfo_max_freq 2>/dev/null)
_L4MAX=$(cat /sys/devices/system/cpu/cpufreq/policy4/cpuinfo_max_freq 2>/dev/null)
[ -n "$_L0MAX" ] && echo "cpu0 $_L0MAX" > /sys/class/thermal/thermal_message/cpu_limits 2>/dev/null
[ -n "$_L4MAX" ] && echo "cpu4 $_L4MAX" > /sys/class/thermal/thermal_message/cpu_limits 2>/dev/null
# PowerSuspend screen on/off is handled in-kernel since r155
# (screen_state_notifier -> powersuspend panel hook). No userspace
# watcher needed anymore; kernel handles brightness 0-crossing.
