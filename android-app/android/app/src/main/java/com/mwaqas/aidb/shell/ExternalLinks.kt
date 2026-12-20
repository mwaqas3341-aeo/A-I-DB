package com.mwaqas.aidb.shell

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.mwaqas.aidb.shell.data.isOpenableUrl

/**
 * Links added by admins (important links, apps, card addresses, Drive files) always open in the phone's default web
 * browser, never inside this app. Only http(s) addresses are opened.
 */
object ExternalLinks {
    fun open(context: Context, url: String) {
        if (!isOpenableUrl(url)) return
        val uri = Uri.parse(url.trim())
        try {
            // "browser" selector = the default browser app, so another installed app cannot grab the link
            val i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
            i.data = uri
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            return
        } catch (e: Exception) {
            // no default browser selector: fall through to the normal way
        }
        try {
            val i = Intent(Intent.ACTION_VIEW, uri)
            i.addCategory(Intent.CATEGORY_BROWSABLE)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        } catch (e: Exception) {
            // nothing on this phone can open the address
        }
    }
}
