package com.example.security

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Debug
import android.os.Process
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

    private const val VAULT_PINNED_SIG_KEY = "pinned_apk_sig_sha256"

    fun audit(context: Context, vault: KeystoreVault, clockTampered: Boolean): SecurityAuditReport {
        val debugger = checkDebugger()
        val root = checkRoot()
        val hook = checkHookFrameworks() || checkFridaPort()
        val sigHash = readApkSignatureSha256(context)
        val sigMismatch = checkSignaturePinning(vault, sigHash)
        val proxyOrVpn = checkProxyOrVpn(context)
        val cloneEnv = checkCloneEnvironment(context)
        val keystoreOk = vault.isHardwareKeystoreAvailable()

        return SecurityAuditReport(
            isDebuggerDetected = debugger,
            isRootDetected = root,
            isHookFrameworkDetected = hook,
            isSignatureMismatch = sigMismatch,
            isClockTampered = clockTampered,
            isProxyOrVpnDetected = proxyOrVpn,
            isCloneOrVirtualDetected = cloneEnv,
            isKeystoreBacked = keystoreOk,
            apkSignatureSha256 = sigHash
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
            !validStandard || (uidUserId > 0 && uidUserId != 0 && !dataDir.contains("/data/user/$uidUserId/"))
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
                "UNAVAILABLE"
            } else {
                MessageDigest.getInstance("SHA-256")
                    .digest(rawBytes)
                    .joinToString(":") { "%02X".format(it) }
            }
        }.getOrDefault("UNAVAILABLE")
    }

    private fun checkSignaturePinning(vault: KeystoreVault, currentHash: String): Boolean {
        if (currentHash == "UNAVAILABLE") return false
        val pinned = vault.getString(VAULT_PINNED_SIG_KEY)
        return if (pinned.isNullOrBlank()) {
            vault.putString(VAULT_PINNED_SIG_KEY, currentHash)
            false
        } else {
            pinned != currentHash
        }
    }
}
