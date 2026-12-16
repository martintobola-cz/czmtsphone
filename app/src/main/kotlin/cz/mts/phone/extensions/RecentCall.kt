package cz.mts.phone.extensions

import android.content.Context
import android.database.Cursor
import android.os.Build
import android.provider.CallLog
import cz.mts.phone.models.RecentCall

fun RecentCall.toRawString(): String =
    "id=$id;phoneNumber=$phoneNumber;normalizedPhoneNumber=$normalizedPhoneNumber;region=$region;name=$name;photoUri=$photoUri;" +
    "startTS=$startTS;duration=$duration;type=$type;simID=$simID;" +
    "simColor=$simColor;specificNumber=$specificNumber;" +
    "specificType=$specificType;isUnknownNumber=$isUnknownNumber"

fun getCallLogEntry(context: Context, id: Int, all: Boolean): String {
    return try {
        val projection: Array<String>? = if (all) {
            null // všechny sloupce
        } else {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ""
            arrayOf(CallLog.Calls.CALL_SCREENING_COMPONENT_NAME)
        }

        context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            projection,
            "${CallLog.Calls._ID}=?",
            arrayOf(id.toString()),
            null
        )?.use { c ->
            if (!c.moveToFirst()) return@use ""

            if (all) {
                c.columnNames.indices.joinToString(";") { i ->
                    "${c.getColumnName(i)}=${c.valueAsString(i)}"
                }
            } else {
                c.valueAsString(0)
            }
        } ?: ""
    } catch (e: Exception) { // včetně SecurityException (chybí READ_CALL_LOG)
        ""
    }
}

private fun Cursor.valueAsString(index: Int): String = when (getType(index)) {
    Cursor.FIELD_TYPE_NULL -> ""
    Cursor.FIELD_TYPE_BLOB -> "<blob>"
    else -> getString(index) ?: ""
}
