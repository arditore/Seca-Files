package com.seca.files.data

import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

/** The suite's look, as Seca Files sees it. */
data class Colours(
    /** The palette by its stored name, or null for the wallpaper's colours. */
    val palette: String? = null,
    val black: Boolean = false,
    /** Whether Seca Contacts answered: the look is then the suite's, and changing it changes all four apps. */
    val shared: Boolean = false,
)

/**
 * The palette and the black theme, which the Seca apps share.
 *
 * Seca Contacts keeps them, behind a provider only apps signed with its key can reach; the other
 * apps read and write them there, so a palette picked in any one of them is the palette of all.
 * This is the contract of `SharedProfilesContract` in the Seca repository (core/contacts), written
 * out here so Seca Files needs nothing from that module. SharedColoursContractTest pins the names.
 *
 * Without Seca Contacts, Seca Files keeps the choice itself, and says so in its settings.
 */
class SharedColours(context: Context) {

    private val context = context.applicationContext
    private val resolver = this.context.contentResolver
    private val local = this.context.getSharedPreferences("seca_suite_colours", Context.MODE_PRIVATE)

    /** What was last seen, for the very first frame, before the provider has answered. */
    fun remembered(): Colours = Colours(local.getString(KEY_PALETTE, null), local.getBoolean(KEY_BLACK, false))

    suspend fun load(): Colours = withContext(Dispatchers.IO) {
        val shared = try {
            resolver.query(SETTINGS_URI, null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                val palette = c.getColumnIndex(COLUMN_PALETTE).takeIf { it >= 0 }?.let { c.getString(it) }
                val black = c.getColumnIndex(COLUMN_BLACK).takeIf { it >= 0 }?.let { c.getInt(it) == 1 } == true
                Colours(palette, black, shared = true)
            }
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        if (shared != null) remember(shared)
        shared ?: remembered()
    }

    /** Changes the palette: in every Seca app when Seca Contacts is there, here otherwise. */
    suspend fun setPalette(palette: String?) {
        if (!write(ContentValues().apply { put(COLUMN_PALETTE, palette) })) {
            local.edit { if (palette == null) remove(KEY_PALETTE) else putString(KEY_PALETTE, palette) }
        }
    }

    suspend fun setBlack(black: Boolean) {
        if (!write(ContentValues().apply { put(COLUMN_BLACK, if (black) 1 else 0) })) {
            local.edit { putBoolean(KEY_BLACK, black) }
        }
    }

    /** Emits whenever Seca Contacts changes the shared look. */
    fun changes(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        val registered = try {
            resolver.registerContentObserver(BASE_URI, true, observer)
            true
        } catch (_: SecurityException) {
            false
        }
        awaitClose { if (registered) resolver.unregisterContentObserver(observer) }
    }

    private fun remember(colours: Colours) = local.edit {
        if (colours.palette == null) remove(KEY_PALETTE) else putString(KEY_PALETTE, colours.palette)
        putBoolean(KEY_BLACK, colours.black)
    }

    private suspend fun write(values: ContentValues): Boolean = withContext(Dispatchers.IO) {
        try {
            resolver.update(SETTINGS_URI, values, null, null) > 0
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        }
    }

    internal companion object {
        // The contract of Seca Contacts' provider; SharedColoursContractTest holds these to it.
        const val AUTHORITY = "com.seca.contacts.profiles"
        const val PERMISSION = "com.seca.permission.READ_PROFILES"
        val BASE_URI: Uri = "content://$AUTHORITY".toUri()
        val SETTINGS_URI: Uri = Uri.withAppendedPath(BASE_URI, "settings")
        const val COLUMN_PALETTE = "palette"
        const val COLUMN_BLACK = "black"

        private const val KEY_PALETTE = "palette"
        private const val KEY_BLACK = "black"
    }
}
