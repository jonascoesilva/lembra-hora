package br.com.lembrahora.share.localsend

import android.content.Context
import androidx.core.content.edit

internal interface PinLookup {
    fun get(host: String): String?
}

internal class PinStore(context: Context) : PinLookup {
    private val prefs = context.applicationContext.getSharedPreferences("localsend_pins", Context.MODE_PRIVATE)

    override fun get(host: String): String? = prefs.getString("pin:$host", null)

    fun put(host: String, fingerprint: String, alias: String) {
        prefs.edit {
            putString("pin:$host", fingerprint)
            putString("alias:$host", alias)
        }
    }

    fun forget(host: String) = prefs.edit {
        remove("pin:$host")
        remove("alias:$host")
    }

    fun alias(host: String): String? = prefs.getString("alias:$host", null)

    fun matches(host: String, fingerprint: String): Boolean =
        get(host)?.equals(fingerprint, ignoreCase = true) == true
}
