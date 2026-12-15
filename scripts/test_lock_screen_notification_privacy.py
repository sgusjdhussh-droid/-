#!/usr/bin/env python3
"""Static guard: lock-screen chat notifications must be sender/content-free."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = (ROOT / "android/app/src/main/java/com/wesal/chat/NotificationHelper.kt").read_text(encoding="utf-8")


class LockScreenNotificationPrivacyTest(unittest.TestCase):
    def test_private_notification_uses_generic_public_version(self):
        public = SOURCE.split("val lockScreenNotification =", 1)[1].split("val notif =", 1)[0]
        self.assertIn('.setContentTitle("Wesal")', public)
        self.assertIn('.setContentText("لديك رسالة جديدة")', public)
        self.assertIn("VISIBILITY_PUBLIC", public)
        self.assertNotIn("senderTitle", public)
        self.assertNotIn("bodyPreview", public)
        self.assertNotIn("senderAvatar", public)

        private = SOURCE.split("val notif = NotificationCompat.Builder(context, CHANNEL_MESSAGES)", 1)[1].split(
            "try {", 1
        )[0]
        self.assertIn("VISIBILITY_PRIVATE", private)
        self.assertIn("setPublicVersion(lockScreenNotification)", private)
        self.assertIn("setLargeIcon(senderAvatar)", private)

    def test_app_lock_redacts_notification_even_outside_lock_screen(self):
        notify = SOURCE.split("fun notifyNewMessage(", 1)[1].split("fun cancelRoomNotification(", 1)[0]
        self.assertIn("notificationStore.isAppLockEnabled()", notify)
        self.assertIn('if (redactForAppLock) "Wesal"', notify)
        self.assertIn('if (redactForAppLock) "لديك رسالة جديدة"', notify)
        self.assertIn("!redactForAppLock && !room.isGroup", notify)
        self.assertIn("if (!redactForAppLock) addAction(replyAction)", notify)

    def test_digest_private_details_are_redacted_on_lock_screen(self):
        digest = SOURCE.split("fun notifyDailyDigest(", 1)[1].split("fun cancelDigest(", 1)[0]
        public = digest.split("val lockScreenDigest =", 1)[1].split("val notif =", 1)[0]
        self.assertIn('.setContentTitle("Wesal")', public)
        self.assertIn('.setContentText("ملخص جديد — افتح التطبيق")', public)
        self.assertIn("VISIBILITY_PUBLIC", public)
        self.assertNotIn("digest.fullText()", public)
        private = digest.split("val notif = NotificationCompat.Builder(context, CHANNEL_DIGEST)", 1)[1]
        self.assertIn("VISIBILITY_PRIVATE", private)
        self.assertIn("setPublicVersion(lockScreenDigest)", private)
        channels = SOURCE.split("fun ensureChannels(", 1)[1].split("fun notifyNewMessage(", 1)[0]
        digest_channel = channels.split("val digestChannel =", 1)[1]
        self.assertIn("lockscreenVisibility = Notification.VISIBILITY_PRIVATE", digest_channel)


if __name__ == "__main__":
    unittest.main()
