package id.seiran.app

import com.topjohnwu.superuser.Shell
import kotlin.concurrent.thread

data class TuneState(
    val cpufreq: List<String>,
    val cpufreqNow: String?,
    val cpuidle: List<String>,
    val cpuidleNow: String?,
    val io: List<String>,
    val ioNow: String?,
    val recomp: List<String>,
    val recompNow: String?,
    val recompSaved: String?,
)

object Tune {
    private const val DIR = "/data/adb/seiran"
    private const val BOOTFIX = "$DIR/bootfixed"
    private const val CPUFREQ = "/sys/devices/system/cpu/cpufreq"
    private const val CPUIDLE = "/sys/devices/system/cpu/cpuidle"
    private const val IO = "/sys/block/sda/queue/scheduler"
    private const val RECOMP = "/sys/block/zram0/recomp_algorithm"
    private val safe = Regex("^[A-Za-z0-9_.-]+$")

    private fun opts(raw: String?): List<String> =
        (raw ?: "").replace("[", " ").replace("]", " ")
            .split(Regex("\\s+")).filter { safe.matches(it) }.distinct()

    fun load(): TuneState {
        val io = Sys.read(IO, true)
        val rc = Sys.read(RECOMP, true)
        return TuneState(
            cpufreq = opts(Sys.read("$CPUFREQ/policy0/scaling_available_governors", true)),
            cpufreqNow = Sys.read("$CPUFREQ/policy0/scaling_governor", true),
            cpuidle = opts(Sys.read("$CPUIDLE/available_governors", true)),
            cpuidleNow = Sys.read("$CPUIDLE/current_governor", true),
            io = opts(io),
            ioNow = Sys.active(io),
            recomp = opts(rc),
            recompNow = Sys.active(rc),
            recompSaved = Sys.read("$DIR/zram_recomp", true),
        )
    }

    // value must be in the list read from sysfs and match the safe charset
    private fun valid(v: String, list: List<String>) = v in list && safe.matches(v)

    private fun save(name: String, v: String): Boolean =
        Shell.cmd("mkdir -p $DIR", "echo $v > $DIR/$name").exec().isSuccess

    fun setCpufreq(g: String, list: List<String>): Boolean {
        if (!valid(g, list)) return false
        Shell.cmd(
            "echo $g > $CPUFREQ/policy0/scaling_governor",
            "if [ -d $CPUFREQ/policy4 ]; then echo $g > $CPUFREQ/policy4/scaling_governor; fi",
        ).exec()
        val ok0 = Sys.read("$CPUFREQ/policy0/scaling_governor", true) == g
        val p4 = Sys.read("$CPUFREQ/policy4/scaling_governor", true)
        val ok4 = p4 == null || p4 == g
        if (ok0 && ok4) {
            save("cpufreq", g)
            return true
        }
        return false
    }

    fun setCpuidle(g: String, list: List<String>): Boolean {
        if (!valid(g, list)) return false
        Shell.cmd("echo $g > $CPUIDLE/current_governor").exec()
        val ok = Sys.read("$CPUIDLE/current_governor", true) == g
        if (ok) save("cpuidle", g)
        return ok
    }

    /**
     * Boot-time tune: saved picks (or the module defaults — vorpal
     * governor, zstd recompression when the pick is missing/invalid) +
     * the cold-state thermal cap lift. The ROM's late init (init.rc)
     * resets scaling_governor back to its walt default, and mi_thermal
     * re-clamps FREQ_QOS_MAX to a low tier (big cluster stuck at
     * 2.4 GHz when cold). The old Magisk module ran exactly this after
     * boot_completed +3 s; the app now owns it. Runs once per boot
     * (boot_id gate), re-arms itself for the next boot.
     */
    fun bootFix() {
        thread {
            try {
                // One boot-fix per boot: remember this boot's id, re-run after every reboot
                val bid = Sys.read("/proc/sys/kernel/random/boot_id", false)?.trim()
                    ?.takeIf { it.isNotEmpty() } ?: "1"
                if (Sys.read(BOOTFIX, true)?.trim() == bid) return@thread
                // Outlast the ROM's late-init reset (same wait as the old module's service.sh)
                Shell.cmd("until [ \"$(getprop sys.boot_completed)\" = \"1\" ]; do sleep 2; done; sleep 3").exec()
                // Saved pick if valid, else the module default (vorpal) — init.rc
                // picks walt on fresh boots, so a default is required here.
                val avail = opts(Sys.read("$CPUFREQ/policy0/scaling_available_governors", true))
                val gov = Sys.read("$DIR/cpufreq", true)?.trim()
                    ?.takeIf { valid(it, avail) }
                    ?: if ("vorpal" in avail) "vorpal" else null
                if (gov != null) Shell.cmd(
                    "echo $gov > $CPUFREQ/policy0/scaling_governor",
                    "if [ -d $CPUFREQ/policy4 ]; then echo $gov > $CPUFREQ/policy4/scaling_governor; fi",
                ).exec()
                for (p in listOf("0", "4")) {
                    val m = Sys.read("/sys/devices/system/cpu/cpufreq/policy$p/cpuinfo_max_freq", false)
                        ?.trim()?.takeIf { Regex("^\\d+$").matches(it) }
                    if (m != null) Shell.cmd(
                        "echo cpu$p $m > /sys/class/thermal/thermal_message/cpu_limits",
                    ).exec()
                }
                val rAvail = opts(Sys.read(RECOMP, true))
                val rec = Sys.read("$DIR/zram_recomp", true)?.trim()
                    ?.takeIf { valid(it, rAvail) }
                    ?: if ("zstd" in rAvail) "zstd" else null
                if (rec != null) Shell.cmd(
                    "echo algo=$rec priority=1 > /sys/block/zram0/recomp_algorithm",
                ).exec()
                Shell.cmd("echo $bid > $BOOTFIX").exec()
            } catch (_: Throwable) {
            }
        }
    }

    fun setIo(g: String, list: List<String>): Boolean {
        if (!valid(g, list)) return false
        Shell.cmd("for d in /sys/block/sd*/queue/scheduler; do echo $g > \$d; done").exec()
        val ok = Sys.active(Sys.read(IO, true)) == g
        if (ok) save("io", g)
        return ok
    }

    // zram recomp algo can't change live; applied at next boot (module
    // post-fs-data or the app's bootFix, whichever runs first)
    fun setRecomp(a: String, list: List<String>): Boolean {
        if (!valid(a, list)) return false
        return save("zram_recomp", a)
    }

    // Back to the module defaults: drop every saved pick and re-apply the live
    // ones (defaults match service.sh / post-fs-data.sh). zram changes on reboot.
    fun reset(s: TuneState): Boolean {
        val ok = Shell.cmd(
            "rm -f $DIR/cpufreq $DIR/cpuidle $DIR/io $DIR/zram_comp $DIR/zram_recomp",
        ).exec().isSuccess
        if (!ok) return false
        if ("vorpal" in s.cpufreq) {
            save("cpufreq", "vorpal")
            Shell.cmd(
                "echo vorpal > $CPUFREQ/policy0/scaling_governor",
                "if [ -d $CPUFREQ/policy4 ]; then echo vorpal > $CPUFREQ/policy4/scaling_governor; fi",
            ).exec()
        }
        if ("adios" in s.io) {
            Shell.cmd("for d in /sys/block/sd*/queue/scheduler; do echo adios > \$d; done").exec()
        }
        return true
    }
}
