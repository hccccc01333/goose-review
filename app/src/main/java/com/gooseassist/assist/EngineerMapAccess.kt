package com.gooseassist.assist

import android.content.Context
import android.content.Intent
import com.gooseassist.MainActivity

/** Opens only our help screen. Game map interaction belongs to the player. */
object EngineerMapAccess {
    const val EXTRA_GUIDE = "com.gooseassist.extra.ENGINEER_SETUP"

    fun showGuide(context: Context) {
        context.startActivity(Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_GUIDE, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }
}
