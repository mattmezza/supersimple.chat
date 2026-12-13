package chat.supersimple.app.data

import chat.supersimple.app.data.UnifiedPushNotifications.CallInvite
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PushCallInviteTest {
    private val now = 1_700_000_000L
    private val invite = CallInvite(11, 42, "a".repeat(32), now + 45)

    @Test fun acceptsOnlyCurrentInvite() {
        assertTrue(invite.valid(now))
        assertTrue(invite.valid(now + 44))
        assertFalse(invite.valid(now + 45))
        assertTrue(invite.valid(now - 5))
        assertFalse(invite.valid(now - 6))
    }

    @Test fun rejectsInvalidScopeOrRoom() {
        assertFalse(invite.copy(workspace = 0).valid(now))
        assertFalse(invite.copy(channel = -1).valid(now))
        assertFalse(invite.copy(room = "A".repeat(32)).valid(now))
        assertFalse(invite.copy(room = "a".repeat(33)).valid(now))
    }
}
