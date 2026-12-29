package de.ashberg.labeldroid

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri

/** Bitte um eine Bewertung. Sie kommt nur, wenn die App aus Google Play stammt; GitHub-Nutzer könnten dort nicht bewerten. */
object Rating {
    const val PLAY = "com.android.vending"
    private const val EVERY = 5

    /** Nach dem fünften Druck; wer die Frage nur wegwischt, sieht sie fünf Drucke später wieder. */
    fun due(prints: Int, store: String?, done: Boolean) = store == PLAY && !done && prints > 0 && prints % EVERY == 0

    /** App, die LabelDroid installiert hat. */
    fun store(ctx: Context): String? = runCatching {
        if (Build.VERSION.SDK_INT >= 30) ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
        else @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(ctx.packageName)
    }.getOrNull()

    fun open(ctx: Context) {
        val id = "de.ashberg.labeldroid"
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=$id".toUri()).setPackage(PLAY)) }
            .onFailure { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$id".toUri())) } }
    }
}

@Composable
fun RatingDialog(vm: EditorViewModel) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = { vm.closeRating(false) },
        title = { Text(stringResource(R.string.rate_title)) },
        text = { Text(stringResource(R.string.rate_text)) },
        confirmButton = { Button({ vm.closeRating(true); Rating.open(ctx) }) { Text(stringResource(R.string.rate_yes)) } },
        dismissButton = { TextButton({ vm.closeRating(true) }) { Text(stringResource(R.string.rate_never)) } },
    )
}
