package com.lifehub.app.host

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.lifehub.pluginapi.HostCalendarEventRequest
import com.lifehub.pluginapi.HostCalendarEventResult
import com.lifehub.pluginapi.PluginHostProtocol
import java.util.Calendar
import java.util.TimeZone
import kotlinx.serialization.decodeFromString

/** 通过系统 CalendarContract 写入事件；日历账户与权限由宿主统一处理。 */
internal object HostCalendarWriter {

    private const val DAY_MILLIS = 24L * 60 * 60 * 1000

    fun insert(context: Context, payload: String?): HostCalendarEventResult {
        requireCalendarPermission(context)
        val request = runCatching {
            PluginHostProtocol.json.decodeFromString<HostCalendarEventRequest>(payload ?: "")
        }.getOrNull() ?: throw HostApiException("日历事件格式不正确")

        val title = request.title.trim()
        if (title.isEmpty()) throw HostApiException("日历事件标题不能为空")
        if (title.length > PluginHostProtocol.MAX_TITLE_LENGTH) {
            throw HostApiException("日历事件标题超过 ${PluginHostProtocol.MAX_TITLE_LENGTH} 字")
        }
        if (request.description.length > PluginHostProtocol.MAX_CALENDAR_DESCRIPTION_LENGTH) {
            throw HostApiException(
                "日历事件描述超过 ${PluginHostProtocol.MAX_CALENDAR_DESCRIPTION_LENGTH} 字",
            )
        }
        if (request.location.length > PluginHostProtocol.MAX_LOCATION_LENGTH) {
            throw HostApiException("日历事件地点超过 ${PluginHostProtocol.MAX_LOCATION_LENGTH} 字")
        }

        val calendarId = resolveCalendarId(context, request.calendarId)
            ?: throw HostApiException("设备上没有可写入的日历账户")
        val range = if (request.allDay) {
            normalizeAllDay(request.startMillis, request.endMillis)
        } else {
            request.startMillis to request.endMillis
        }
        if (range.second <= range.first) throw HostApiException("日历事件结束时间必须晚于开始时间")

        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DESCRIPTION, request.description)
            put(CalendarContract.Events.EVENT_LOCATION, request.location)
            put(CalendarContract.Events.DTSTART, range.first)
            put(CalendarContract.Events.DTEND, range.second)
            put(CalendarContract.Events.ALL_DAY, if (request.allDay) 1 else 0)
            put(
                CalendarContract.Events.EVENT_TIMEZONE,
                if (request.allDay) "UTC" else TimeZone.getDefault().id,
            )
            put(CalendarContract.Events.HAS_ALARM, 0)
        }
        val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: throw HostApiException("写入日历失败")
        return HostCalendarEventResult(
            eventId = ContentUris.parseId(uri),
            uri = uri.toString(),
        )
    }

    private fun requireCalendarPermission(context: Context) {
        val read = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALENDAR,
        ) == PackageManager.PERMISSION_GRANTED
        val write = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CALENDAR,
        ) == PackageManager.PERMISSION_GRANTED
        if (!read || !write) {
            throw HostApiException("未获得日历读写权限，请在系统设置中允许 LifeHub 访问日历")
        }
    }

    private fun resolveCalendarId(context: Context, requestedId: Long?): Long? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
        )
        val selection: String
        val selectionArgs: Array<String>
        val sortOrder: String?
        if (requestedId != null) {
            selection = "${CalendarContract.Calendars._ID} = ?"
            selectionArgs = arrayOf(requestedId.toString())
            sortOrder = null
        } else {
            selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ? " +
                "AND ${CalendarContract.Calendars.VISIBLE} = 1"
            selectionArgs = arrayOf(
                CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString(),
            )
            sortOrder = "${CalendarContract.Calendars.IS_PRIMARY} DESC, " +
                "${CalendarContract.Calendars._ID} ASC"
        }
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val accessLevel = cursor.getInt(1)
                if (accessLevel >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) {
                    return id
                }
            }
        }
        return null
    }

    private fun normalizeAllDay(startMillis: Long, endMillis: Long): Pair<Long, Long> {
        val startUtc = utcMidnight(startMillis)
        val endUtc = utcMidnight(endMillis)
        return startUtc to if (endUtc <= startUtc) startUtc + DAY_MILLIS else endUtc
    }

    private fun utcMidnight(millis: Long): Long {
        val local = Calendar.getInstance().apply { timeInMillis = millis }
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(
                local.get(Calendar.YEAR),
                local.get(Calendar.MONTH),
                local.get(Calendar.DAY_OF_MONTH),
            )
        }.timeInMillis
    }
}
