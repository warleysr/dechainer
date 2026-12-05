package io.github.warleysr.dechainer.data

import android.content.Context
import android.os.Process
import android.os.UserManager
import androidx.core.content.edit

/**
 * Profiles that may stay on the device alongside Déchaîner as device owner (managed profiles, such as an
 * employer's work profile or a phone maker's secure folder reported as `profile.MANAGED`, and app-cloning
 * profiles), and which ones the user chose to keep.
 *
 * Nothing is kept or removed by default: setup lists every such profile and doesn't continue until each
 * one has been explicitly kept or removed. Kept profiles are recorded with their kind and name; Config
 * shows the profiles that exist now ([otherProfiles]) and uses the names only while they match.
 */
object ProfileChoices {

    /** Android user types: `profile.MANAGED` and `profile.CLONE`. */
    enum class Kind { MANAGED, CLONE }

    /**
     * The profiles on the device besides this user's own, as Android reports them now: [count], and their
     * [names] from setup when the recorded choices still match (otherwise null, so nothing stale shows).
     */
    data class OtherProfiles(val count: Int, val names: List<String>?)

    /** [adminPackage] is the app running a managed profile, when known. */
    data class Profile(val id: Int, val name: String, val kind: Kind, val adminPackage: String? = null)

    private const val PREFS_NAME = "profile_choices"
    private const val KEY_KEPT = "kept"
    private const val SEPARATOR = '\t'

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Reads the profiles that exist now through [UserManager], so it needs no shell access. */
    fun otherProfiles(context: Context): OtherProfiles {
        val count = context.getSystemService(UserManager::class.java)?.userProfiles
            ?.count { it != Process.myUserHandle() } ?: 0
        return OtherProfiles(count, namesFor(keptProfiles(context), count))
    }

    /** The recorded names, only when there's one record per existing profile. */
    internal fun namesFor(kept: List<Profile>, count: Int): List<String>? =
        kept.takeIf { count > 0 && it.size == count }?.map { it.name }

    fun keptProfiles(context: Context): List<Profile> =
        prefs(context).getStringSet(KEY_KEPT, emptySet()).orEmpty().mapNotNull(::decode).sortedBy { it.id }

    fun keep(context: Context, profile: Profile) {
        val others = keptProfiles(context).filter { it.id != profile.id }
        prefs(context).edit { putStringSet(KEY_KEPT, (others + profile).mapTo(mutableSetOf(), ::encode)) }
    }

    /** The profiles on the device that still need a decision. */
    fun undecided(context: Context, present: List<Profile>): List<Profile> {
        val kept = keptProfiles(context).map { it.id }.toSet()
        return present.filter { it.id !in kept }
    }

    /** Drops records of kept profiles that no longer exist on the device. */
    fun forgetMissing(context: Context, present: List<Profile>) {
        val presentIds = present.map { it.id }.toSet()
        val kept = keptProfiles(context)
        val stillThere = kept.filter { it.id in presentIds }
        if (stillThere.size != kept.size) {
            prefs(context).edit { putStringSet(KEY_KEPT, stillThere.mapTo(mutableSetOf(), ::encode)) }
        }
    }

    private fun encode(profile: Profile) =
        listOf(profile.id, profile.kind.name, profile.adminPackage.orEmpty(), profile.name).joinToString("$SEPARATOR")

    private fun decode(entry: String): Profile? {
        val parts = entry.split(SEPARATOR, limit = 4)
        if (parts.size != 4) return null
        val id = parts[0].toIntOrNull() ?: return null
        val kind = Kind.entries.firstOrNull { it.name == parts[1] } ?: return null
        return Profile(id, parts[3], kind, parts[2].ifEmpty { null })
    }
}
