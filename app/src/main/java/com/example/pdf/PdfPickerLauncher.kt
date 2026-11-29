package com.example.pdf

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable

/**
 * Custom Storage Access Framework contract for selecting PDF documents from local device
 * storage or document providers without requiring broad storage permissions.
 */
class PickPdfDocumentContract : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent {
        return super.createIntent(context, input).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
            putExtra(Intent.EXTRA_LOCAL_ONLY, false)
        }
    }
}

@Composable
fun rememberPdfPickerLauncher(
    onPdfSelected: (Uri) -> Unit
): ManagedActivityResultLauncher<Array<String>, Uri?> {
    return rememberLauncherForActivityResult(
        contract = PickPdfDocumentContract()
    ) { uri: Uri? ->
        if (uri != null) {
            onPdfSelected(uri)
        }
    }
}
