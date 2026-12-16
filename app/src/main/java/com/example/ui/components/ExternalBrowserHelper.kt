package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.example.data.remote.NetworkModule

fun openSafeHttpsInBrowser(context: Context, rawUrl: String) {
    if (!NetworkModule.isSafeHttpsUrl(rawUrl)) {
        Toast.makeText(context, "Endereço bloqueado por segurança (use apenas HTTPS).", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "Nenhum navegador encontrado para abrir o link.", Toast.LENGTH_SHORT).show()
    }
}
