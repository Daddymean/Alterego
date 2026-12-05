package com.example.data.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import com.example.util.PiiRedactor
import com.example.util.SanitizationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class PendingPhoneScan(
    val id: String = java.util.UUID.randomUUID().toString(),
    val sourceType: String, // "CALENDAR", "DOCUMENT", "VISUAL"
    val sourceLabel: String,
    val itemsScannedCount: Int,
    val sanitizationResult: SanitizationResult,
    val strippedBitmap: Bitmap? = null
)

class PhoneDataCollector(private val context: Context) {

    fun hasCalendarPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Reads generalized 30-day calendar rhythm & recurring focus themes using READ_CALENDAR.
     * Never queries attendee emails, phone numbers, or organizer identifiers, and scrubs
     * all titles/notes locally via PiiRedactor.
     */
    suspend fun scanCalendarRhythm(strictPiiMode: Boolean): Result<PendingPhoneScan> = withContext(Dispatchers.IO) {
        if (!hasCalendarPermission()) {
            return@withContext Result.failure(SecurityException("Calendar permission not granted."))
        }

        try {
            val now = System.currentTimeMillis()
            val thirtyDaysAgo = now - 30L * 24 * 60 * 60 * 1000
            val sevenDaysAhead = now + 7L * 24 * 60 * 60 * 1000

            val projection = arrayOf(
                CalendarContract.Events.TITLE,
                CalendarContract.Events.DTSTART,
                CalendarContract.Events.DTEND,
                CalendarContract.Events.ALL_DAY
            )

            val selection = "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ?"
            val selectionArgs = arrayOf(thirtyDaysAgo.toString(), sevenDaysAhead.toString())

            val titles = mutableListOf<String>()
            var morningCount = 0
            var afternoonCount = 0
            var eveningCount = 0
            var weekendCount = 0
            var totalEvents = 0

            val cal = Calendar.getInstance()
            val dayFormat = SimpleDateFormat("EEE", Locale.US)

            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${CalendarContract.Events.DTSTART} DESC"
            )?.use { cursor ->
                val titleIdx = cursor.getColumnIndex(CalendarContract.Events.TITLE)
                val startIdx = cursor.getColumnIndex(CalendarContract.Events.DTSTART)

                while (cursor.moveToNext() && totalEvents < 80) {
                    val rawTitle = if (titleIdx >= 0) cursor.getString(titleIdx).orEmpty() else ""
                    val startMs = if (startIdx >= 0) cursor.getLong(startIdx) else 0L
                    if (rawTitle.isBlank()) continue

                    totalEvents++
                    if (startMs > 0L) {
                        cal.timeInMillis = startMs
                        val hour = cal.get(Calendar.HOUR_OF_DAY)
                        val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
                        when {
                            hour < 12 -> morningCount++
                            hour < 17 -> afternoonCount++
                            else -> eveningCount++
                        }
                        if (dayOfWeek == Calendar.SATURDAY || dayOfWeek == Calendar.SUNDAY) {
                            weekendCount++
                        }
                    }

                    val scrubbedTitle = PiiRedactor.scrub(rawTitle, strictPiiMode).sanitizedText
                    if (scrubbedTitle.isNotBlank()) {
                        val dayLabel = if (startMs > 0L) dayFormat.format(Date(startMs)) else ""
                        titles.add("[$dayLabel] $scrubbedTitle")
                    }
                }
            }

            if (totalEvents == 0) {
                return@withContext Result.failure(
                    IllegalStateException("No calendar events found in the last 30 days on this device.")
                )
            }

            val rawAggregate = buildString {
                appendLine("30-Day Schedule Cadence Snapshot ($totalEvents events):")
                appendLine("- Morning blocks: $morningCount | Afternoon blocks: $afternoonCount | Evening blocks: $eveningCount | Weekend items: $weekendCount")
                appendLine("- Sanitized event themes:")
                titles.take(25).forEach { appendLine("  * $it") }
            }

            val finalSanitization = PiiRedactor.scrub(rawAggregate, strictPiiMode)
            Result.success(
                PendingPhoneScan(
                    sourceType = "CALENDAR",
                    sourceLabel = "$totalEvents Calendar Events (30-Day Rhythm)",
                    itemsScannedCount = totalEvents,
                    sanitizationResult = finalSanitization
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Reads user-selected text/markdown/json notes or exports via SAF (zero manifest permissions).
     * Caps text length and scrubs PII deterministically before previewing to the user.
     */
    suspend fun scanSelectedDocuments(
        uris: List<Uri>,
        strictPiiMode: Boolean
    ): Result<PendingPhoneScan> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No files selected."))
        }

        try {
            val combined = StringBuilder()
            val fileNames = mutableListOf<String>()

            for (uri in uris.take(5)) {
                val displayName = resolveDisplayName(uri) ?: "Selected Note"
                val scrubbedName = PiiRedactor.scrub(displayName, strictPiiMode).sanitizedText
                fileNames.add(scrubbedName)

                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                    reader.readText().take(6000)
                }.orEmpty()

                if (text.isNotBlank()) {
                    combined.appendLine("--- Document: $scrubbedName ---")
                    combined.appendLine(text)
                    combined.appendLine()
                }
            }

            if (combined.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Selected files contained no readable text.")
                )
            }

            val sanitization = PiiRedactor.scrub(combined.toString(), strictPiiMode)
            Result.success(
                PendingPhoneScan(
                    sourceType = "DOCUMENT",
                    sourceLabel = "${uris.size} Selected File(s): ${fileNames.joinToString(", ").take(45)}",
                    itemsScannedCount = uris.size,
                    sanitizationResult = sanitization
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Decodes a user-selected photo via Android Photo Picker and strips EXIF metadata
     * (GPS, device serial, timestamps) by re-encoding a fresh pixel buffer in memory.
     */
    suspend fun prepareVisualNoteForReview(uri: Uri): Result<PendingPhoneScan> = withContext(Dispatchers.IO) {
        try {
            val rawBitmap = if (Build.VERSION.SDK_INT < 28) {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            } else {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source)
            } ?: return@withContext Result.failure(IllegalStateException("Unable to decode selected image."))

            // Re-compress in-memory to strip all EXIF/GPS/device metadata cleanly
            val out = ByteArrayOutputStream()
            rawBitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            val cleanBytes = out.toByteArray()
            val strippedBitmap = BitmapFactory.decodeByteArray(cleanBytes, 0, cleanBytes.size)
                ?: rawBitmap

            Result.success(
                PendingPhoneScan(
                    sourceType = "VISUAL",
                    sourceLabel = "Selected Visual Note (EXIF & GPS Stripped)",
                    itemsScannedCount = 1,
                    sanitizationResult = SanitizationResult(
                        sanitizedText = "Visual note ready for cognitive theme extraction. EXIF GPS coordinates, camera metadata, and device tags have been stripped on-device.",
                        totalRedactions = 1,
                        breakdown = mapOf("EXIF/GPS headers" to 1)
                    ),
                    strippedBitmap = strippedBitmap
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
