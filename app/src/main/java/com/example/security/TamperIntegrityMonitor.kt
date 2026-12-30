package com.example.security

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Debug
import android.os.Process
import com.example.BuildConfig
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest

data class SecurityAuditReport(
    val isDebuggerDetected: Boolean,
    val isRootDetected: Boolean,
    val isHookFrameworkDetected: Boolean,
    val isSignatureMismatch: Boolean,
    val isClockTampered: Boolean,
    val isProxyOrVpnDetected: Boolean,
    val isCloneOrVirtualDetected: Boolean,
    val isKeystoreBacked: Boolean,
    val apkSignatureSha256: String
) {
    val hasCriticalThreat: Boolean
        get() = isDebuggerDetected ||
            isHookFrameworkDetected ||
            isSignatureMismatch ||
            isClockTampered ||
            isCloneOrVirtualDetected
}

object TamperIntegrityMonitor {

    private const val DYNAMIC_CACHE_TTL_MS = 10_000L

    private data class StaticInstallCheck(
        val packageName: String,
        val sigHash: String,
        val sigMismatch: Boolean,
        val cloneEnv: Boolean
    )

    private data class DynamicEnvSnapshot(
        val checkedAtElapsedMs: Long,
        val root: Boolean,
        val hookWithoutPort: Boolean,
        val fridaPort: Boolean,
        val proxyOrVpn: Boolean,
        val keystoreOk: Boolean
    )

    private val lock = Any()
    @Volatile private var staticCache: StaticInstallCheck? = null
    @Volatile private var dynamicCache: DynamicEnvSnapshot? = null

    internal fun clearCacheForTest() {
        synchronized(lock) {
            staticCache = null
            dynamicCache = null
        }
    }

    fun audit(context: Context, vault: VaultStore, clockTampered: Boolean): SecurityAuditReport {
        val debugger = checkDebugger()
        val pkgName = context.packageName
        val staticInfo = staticCache?.takeIf { it.packageName == pkgName } ?: synchronized(lock) {
            staticCache?.takeIf { it.packageName == pkgName } ?: run {
                val sigHash = readApkSignatureSha256(context)
                val sigMismatch = ApkSignaturePins.isMismatch(ApkSignaturePins.expectedHashes(BuildConfig.DEBUG), sigHash)
                val cloneEnv = checkCloneEnvironment(context)
                StaticInstallCheck(pkgName, sigHash, sigMismatch, cloneEnv).also { staticCache = it }
            }
        }

        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        val cachedDyn = dynamicCache
        val dyn = if (cachedDyn != null && nowElapsed - cachedDyn.checkedAtElapsedMs in 0L until DYNAMIC_CACHE_TTL_MS) {
            cachedDyn
        } else {
            synchronized(lock) {
                val rechecked = dynamicCache
                if (rechecked != null && nowElapsed - rechecked.checkedAtElapsedMs in 0L until DYNAMIC_CACHE_TTL_MS) {
                    rechecked
                } else {
                    DynamicEnvSnapshot(
                        checkedAtElapsedMs = nowElapsed,
                        root = checkRoot(),
                        hookWithoutPort = checkHookFrameworks(),
                        fridaPort = checkFridaPort(),
                        proxyOrVpn = checkProxyOrVpn(context),
                        keystoreOk = vault.isHardwareKeystoreAvailable()
                    ).also { dynamicCache = it }
                }
            }
        }

        return SecurityAuditReport(
            isDebuggerDetected = debugger,
            isRootDetected = dyn.root,
            isHookFrameworkDetected = dyn.hookWithoutPort || dyn.fridaPort,
            isSignatureMismatch = staticInfo.sigMismatch,
            isClockTampered = clockTampered,
            isProxyOrVpnDetected = dyn.proxyOrVpn,
            isCloneOrVirtualDetected = staticInfo.cloneEnv,
            isKeystoreBacked = dyn.keystoreOk,
            apkSignatureSha256 = staticInfo.sigHash
        )
    }

    private fun checkDebugger(): Boolean {
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) return true
        return readTracerPid() > 0
    }

    private fun readTracerPid(): Int {
        return runCatching {
            File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("TracerPid:") }
                    ?.substringAfter("TracerPid:")
                    ?.trim()
                    ?.toIntOrNull() ?: 0
            }
        }.getOrDefault(0)
    }

    private fun checkRoot(): Boolean {
        val buildTags = Build.TAGS
        if (buildTags != null && buildTags.contains("test-keys")) return true
        val suPaths = listOf(
            "/system/app/Superuser.apk",
            "/sbin/su",
            "/system/bin/su",
            "/system/xbin/su",
            "/data/local/xbin/su",
            "/data/local/bin/su",
            "/system/sd/xbin/su",
            "/system/bin/failsafe/su",
            "/data/local/su",
            "/su/bin/su",
            "/sbin/magisk",
            "/system/bin/magisk",
            "/data/adb/ksu",
            "/data/adb/ap"
        )
        return suPaths.any { runCatching { File(it).exists() }.getOrDefault(false) }
    }

    private fun checkHookFrameworks(): Boolean {
        return runCatching {
            val suspicious = listOf("frida", "xposed", "lsposed", "edxposed", "substrate", "zygisk", "gadget")
            File("/proc/self/maps").useLines { lines ->
                lines.any { line ->
                    val lower = line.lowercase()
                    suspicious.any { lower.contains(it) }
                }
            }
        }.getOrDefault(false)
    }

    private fun checkFridaPort(): Boolean {
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", 27042), 35)
                true
            }
        }.getOrDefault(false)
    }

    private fun checkProxyOrVpn(context: Context): Boolean {
        val sysProxy = !System.getProperty("http.proxyHost").isNullOrBlank() ||
            !System.getProperty("https.proxyHost").isNullOrBlank()
        if (sysProxy) return true
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }.getOrDefault(false)
    }

    private fun checkCloneEnvironment(context: Context): Boolean {
        return runCatching {
            val dataDir = context.filesDir.absolutePath
            val pkg = context.packageName
            // Standard paths look like /data/user/<userId>/<pkg>/files or /data/data/<pkg>/files
            val validStandard = dataDir.contains("/$pkg/") &&
                (dataDir.startsWith("/data/user/") || dataDir.startsWith("/data/data/"))
            val uidUserId = Process.myUid() / 100000
            !validStandard || (uidUserId > 0 && !dataDir.contains("/data/user/$uidUserId/"))
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    fun readApkSignatureSha256(context: Context): String {
        return runCatching {
            val pm = context.packageManager
            val pkgName = context.packageName
            val rawBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signers = info.signingInfo?.apkContentsSigners
                signers?.firstOrNull()?.toByteArray()
            } else {
                val info = pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (rawBytes == null) {
                ApkSignaturePins.UNAVAILABLE
            } else {
                MessageDigest.getInstance("SHA-256")
                    .digest(rawBytes)
                    .joinToString(":") { "%02X".format(it) }
            }
        }.getOrDefault(ApkSignaturePins.UNAVAILABLE)
    }
}
