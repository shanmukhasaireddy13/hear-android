package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import io.github.grapedjuice.ytmrs.innertube.update.UpdateCheck
import io.github.grapedjuice.ytmrs.innertube.update.UpdateProblem
import java.io.File
import java.security.MessageDigest

/** What Android goes by when one package is installed over another. */
internal data class PackageFacts(
    val name: String,
    val versionCode: Long,
    val versionName: String,
    /** SHA-256 of the certificates it is signed with now. */
    val signers: Set<String>,
    /** The ones it was signed with before, when its key was changed properly. */
    val earlierSigners: Set<String> = emptySet(),
)

/** Whether a downloaded package can go over the installed app, found out before Android is asked. */
internal object UpdatePackage {
    /** What speaks against installing [apk]; null when nothing does. */
    fun problem(context: Context, apk: File): UpdateProblem? {
        val pm = context.packageManager
        val installed = facts(pm.getPackageInfo(context.packageName, flags))
        val new = try {
            pm.getPackageArchiveInfo(apk.path, flags)?.let(::facts)
        } catch (_: RuntimeException) {
            // Some phones throw on a file they can't read.
            null
        }
        return compare(installed, new)
    }

    fun compare(installed: PackageFacts, new: PackageFacts?): UpdateProblem? = when {
        new == null || new.signers.isEmpty() -> UpdateProblem.Damaged
        new.name != installed.name -> UpdateProblem.OtherApp
        !sameKey(installed, new) -> UpdateProblem.OtherKey
        new.versionCode > installed.versionCode -> null
        // Test builds share the version code of the release they lead up to.
        new.versionCode == installed.versionCode && UpdateCheck.newer(new.versionName, installed.versionName) -> null
        else -> UpdateProblem.NotNewer
    }

    /** The same certificates, or a new one that the installed one vouched for (a changed key). */
    private fun sameKey(installed: PackageFacts, new: PackageFacts): Boolean =
        installed.signers.isNotEmpty() &&
            (installed.signers == new.signers || (installed.signers.size == 1 && new.signers.size == 1 && installed.signers.first() in new.earlierSigners))

    // Android 9 and 10 read a file's certificates only when asked the old way too.
    @Suppress("DEPRECATION")
    private val flags: Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun facts(p: PackageInfo): PackageFacts {
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        return PackageFacts(
            name = p.packageName,
            versionCode = PackageInfoCompat.getLongVersionCode(p),
            versionName = p.versionName.orEmpty(),
            signers = hashes((if (modern) p.signingInfo?.apkContentsSigners else null) ?: p.signatures),
            earlierSigners = hashes(if (modern) p.signingInfo?.signingCertificateHistory else null),
        )
    }

    private fun hashes(signatures: Array<Signature>?): Set<String> = signatures.orEmpty().mapTo(HashSet()) { s ->
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
