package com.riyadm.appset.ui

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import com.riyadm.appset.R
import java.util.Date

fun formatTime(context: Context, millis: Long): String {
    val time = DateFormat.getTimeFormat(context).format(Date(millis))
    return if (DateUtils.isToday(millis)) time else "${DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)}, $time"
}

fun formatDay(context: Context, millis: Long): String = when {
    DateUtils.isToday(millis) -> context.getString(R.string.today)
    DateUtils.isToday(millis + DateUtils.DAY_IN_MILLIS) -> context.getString(R.string.yesterday)
    else -> DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL)
}

fun formatDuration(context: Context, millis: Long): String {
    val seconds = (millis / 1000).toInt()
    return when {
        seconds == 0 -> context.getString(R.string.right_away)
        seconds < 60 -> context.resources.getQuantityString(R.plurals.seconds, seconds, seconds)
        seconds < 3600 -> context.resources.getQuantityString(R.plurals.minutes, seconds / 60, seconds / 60)
        else -> context.resources.getQuantityString(R.plurals.hours, seconds / 3600, seconds / 3600)
    }
}
