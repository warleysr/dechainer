package io.github.warleysr.dechainer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Device owner setup when other profiles exist: what blocks, what may be kept, and the user's choices. */
@RunWith(RobolectricTestRunner::class)
class DeviceOwnerProfilesTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    // `cmd user list -v` format with user types (Android 13+). Names and packages are illustrative.
    private val users = """
        3 users:

        0: id=0, name=Owner, type=full.SYSTEM, flags=ADMIN|FULL|INITIALIZED|MAIN|PRIMARY|SYSTEM (running) (current)
        1: id=10, name=Work profile, type=profile.MANAGED, flags=INITIALIZED|MANAGED_PROFILE|PROFILE (parentId=0) (running) (profile-owner)
        2: id=11, name=Cloned apps, type=profile.CLONE, flags=INITIALIZED|PROFILE (parentId=0) (running)
    """.trimIndent()

    private val owner = "0: id=0, name=Owner, type=full.SYSTEM, flags=ADMIN|FULL|PRIMARY|SYSTEM"

    private val owners = """
        2 owners:
        User 10: admin=com.example.workpolicy/.AdminReceiver,ProfileOwner
        User 10: admin=com.example.workpolicy/.AdminReceiver,ManagedProfileOwner(parentUserId=0)
    """.trimIndent()

    private fun parse(output: String, ownerByUser: Map<Int, String> = emptyMap()) =
        DeviceOwnerRepository.parseOtherUsers(output, ownerByUser)!!

    @Test
    fun `managed and clone profiles don't block setup`() {
        parse(users).blocking.shouldBeEmpty()
    }

    @Test
    fun `managed and clone profiles are offered for a decision, with the managed profile's admin`() {
        parse(users, DeviceOwnerRepository.parseProfileOwners(owners)).keepable shouldBe listOf(
            ProfileChoices.Profile(10, "Work profile", ProfileChoices.Kind.MANAGED, "com.example.workpolicy"),
            ProfileChoices.Profile(11, "Cloned apps", ProfileChoices.Kind.CLONE, null)
        )
    }

    @Test
    fun `output without user types can't be classified, so the caller fails closed`() {
        val withoutTypes = "0: id=0, name=Owner, flags=PRIMARY\n1: id=10, name=Work profile, flags=MANAGED_PROFILE (parentId=0)"
        DeviceOwnerRepository.parseOtherUsers(withoutTypes, emptyMap()) shouldBe null
    }

    @Test
    fun `a user named to look like a profile type still blocks`() {
        val spoofed = "$owner\n3: id=12, name=Me, type=profile.CLONE, flags=X, type=full.SECONDARY, flags=FULL|INITIALIZED"
        val parsed = parse(spoofed)
        parsed.blocking shouldBe listOf("Me, type=profile.CLONE, flags=X")
        parsed.keepable.shouldBeEmpty()
    }

    @Test
    fun `a profile type without a parent still blocks`() {
        parse("$owner\n3: id=12, name=Orphan, type=profile.MANAGED, flags=PROFILE").blocking shouldBe listOf("Orphan")
    }

    @Test
    fun `output that doesn't list the owner can't be trusted, so the caller fails closed`() {
        DeviceOwnerRepository.parseOtherUsers("1: id=10, name=Work profile, type=profile.MANAGED, flags=PROFILE (parentId=0)", emptyMap()) shouldBe null
    }

    @Test
    fun `Config shows recorded names only while there's one per existing profile`() {
        val kept = listOf(
            ProfileChoices.Profile(10, "Work profile", ProfileChoices.Kind.MANAGED),
            ProfileChoices.Profile(11, "Cloned apps", ProfileChoices.Kind.CLONE)
        )
        ProfileChoices.namesFor(kept, 2) shouldBe listOf("Work profile", "Cloned apps")
        ProfileChoices.namesFor(kept, 1) shouldBe null
        ProfileChoices.namesFor(emptyList(), 2) shouldBe null
        ProfileChoices.namesFor(emptyList(), 0) shouldBe null
    }

    @Test
    fun `the legacy user list blocks on every other user`() {
        val legacy = "Users:\n\tUserInfo{0:Owner:c13} running\n\tUserInfo{10:Work profile:1030} running\n\tUserInfo{11:Guest:14}"
        DeviceOwnerRepository.parseLegacyUserNames(legacy) shouldBe listOf("Work profile", "Guest")
    }

    @Test
    fun `a legacy user list without the owner can't be trusted`() {
        DeviceOwnerRepository.parseLegacyUserNames("Users:\n") shouldBe null
        DeviceOwnerRepository.parseLegacyUserNames("Error: unknown command") shouldBe null
    }

    @Test
    fun `a user name with a line break can't pass a secondary user off as a profile`() {
        val wrapped = owner + "\n" +
            "1: id=12, name=x, type=profile.MANAGED, flags=0 (parentId=0)\n" +
            "y, type=full.SECONDARY, flags=INITIALIZED"
        DeviceOwnerRepository.parseOtherUsers(wrapped, emptyMap()) shouldBe null
    }

    @Test
    fun `other users and profiles still block setup`() {
        val output = users + """

            3: id=12, name=Second user, type=full.SECONDARY, flags=FULL|INITIALIZED
            4: id=13, name=Guest, type=full.GUEST, flags=FULL|GUEST|INITIALIZED
            5: id=14, name=Private space, type=profile.PRIVATE, flags=INITIALIZED|PROFILE (parentId=0)
            6: id=15, name=Something new, type=profile.FUTURE_TYPE, flags=PROFILE (parentId=0)
        """.trimIndent()
        val parsed = parse(output)
        parsed.blocking shouldBe listOf("Second user", "Guest", "Private space", "Something new")
        parsed.keepable.map { it.id } shouldBe listOf(10, 11)
    }

    @Test
    fun `profile owners are not mistaken for a device owner`() {
        DeviceOwnerRepository.parseDeviceOwner(owners) shouldBe null
        DeviceOwnerRepository.parseDeviceOwner("0 owners:") shouldBe null
    }

    @Test
    fun `the device owner is found among profile owners`() {
        val output = owners.replace(
            "2 owners:",
            "3 owners:\nUser  0: admin=com.example.dpc/.AdminReceiver,DeviceOwner,Affiliated"
        )
        DeviceOwnerRepository.parseDeviceOwner(output) shouldBe Pair("com.example.dpc", "com.example.dpc/.AdminReceiver")
    }

    @Test
    fun `nothing is decided until the user keeps a profile`() {
        val present = parse(users).keepable
        ProfileChoices.undecided(context, present) shouldBe present

        ProfileChoices.keep(context, present[0])
        ProfileChoices.undecided(context, present) shouldBe listOf(present[1])
        ProfileChoices.keptProfiles(context) shouldBe listOf(present[0])
    }

    @Test
    fun `kept profiles round-trip with their admin and names containing separators`() {
        val profile = ProfileChoices.Profile(10, "Work: profile, 2", ProfileChoices.Kind.MANAGED, "com.example.workpolicy")
        ProfileChoices.keep(context, profile)
        ProfileChoices.keptProfiles(context) shouldBe listOf(profile)
    }

    @Test
    fun `records of removed profiles are forgotten`() {
        val present = parse(users).keepable
        present.forEach { ProfileChoices.keep(context, it) }

        ProfileChoices.forgetMissing(context, listOf(present[1]))
        ProfileChoices.keptProfiles(context) shouldBe listOf(present[1])
    }
}
