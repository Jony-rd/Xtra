package com.github.andreyasadchy.xtra.ui.multiview

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.github.andreyasadchy.xtra.ui.main.MainActivity

internal object MultiviewFloatingLauncher {
    private const val FREEFORM_WINDOWING_MODE = 5
    private const val MIUI_FREEFORM_FLAG = 0x00002000

    fun buildIntent(context: Context, floatingWindow: Boolean): Intent {
        return Intent(context, MainActivity::class.java).apply {
            if (floatingWindow) {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        MIUI_FREEFORM_FLAG,
                )
                putExtra("miui.intent.extra.START_ACTIVITY_WHEN_LOCKED", true)
            } else {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
            }
        }
    }

    fun buildActivityOptions(floatingWindow: Boolean, allowBackgroundStart: Boolean): ActivityOptions {
        val options = ActivityOptions.makeBasic()
        if (floatingWindow && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val setWindowingMode = ActivityOptions::class.java.methods.firstOrNull {
                    it.name == "setLaunchWindowingMode" && it.parameterTypes.size == 1
                }
                setWindowingMode?.invoke(options, FREEFORM_WINDOWING_MODE)
            }
        }
        if (allowBackgroundStart && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            options.setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            )
        }
        return options
    }

    fun buildPendingIntent(
        context: Context,
        requestCode: Int,
        floatingWindow: Boolean,
    ): PendingIntent {
        val intent = buildIntent(context, floatingWindow)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return if (floatingWindow && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val opts = buildActivityOptions(floatingWindow = true, allowBackgroundStart = false).toBundle()
            PendingIntent.getActivity(context, requestCode, intent, flags, opts)
        } else {
            PendingIntent.getActivity(context, requestCode, intent, flags)
        }
    }

    fun launch(context: Context, requestCode: Int, floatingWindow: Boolean) {
        val pi = buildPendingIntent(context, requestCode, floatingWindow)
        val sent = runCatching {
            val opts = buildActivityOptions(
                floatingWindow = floatingWindow,
                allowBackgroundStart = true,
            ).toBundle()
            pi.send(context, 0, null, null, null, null, opts)
            true
        }.getOrDefault(false)
        if (!sent) {
            val fallbackIntent = buildIntent(context, floatingWindow)
            val fallbackOpts = buildActivityOptions(
                floatingWindow = floatingWindow,
                allowBackgroundStart = false,
            ).toBundle()
            runCatching {
                context.startActivity(fallbackIntent, fallbackOpts)
            }.onFailure {
                runCatching { context.startActivity(buildIntent(context, floatingWindow = false)) }
            }
        }
    }
}
