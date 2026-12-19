#!/usr/bin/env python3
"""Static regression checks for the review-only status authorization SQL."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SQL_PATH = ROOT / "supabase/proposed/202612_status_social_authorization.sql"
SQL = SQL_PATH.read_text(encoding="utf-8")
EVENT = SQL.split("CREATE OR REPLACE FUNCTION public.wesal_status_event(", 1)[1].split(
    "CREATE OR REPLACE FUNCTION public.wesal_status_social(", 1
)[0]
SOCIAL = SQL.split("CREATE OR REPLACE FUNCTION public.wesal_status_social(", 1)[1]


class StatusSocialAuthorizationContract(unittest.TestCase):
    def test_event_rpc_authenticates_and_rejects_invalid_kind(self):
        self.assertIn("auth_token_hash = p_auth_token_hash", EVENT)
        self.assertIn("p_kind is null or p_kind not in ('view', 'like')", EVENT)
        self.assertIn("s.expires_at > now()", EVENT)

    def test_event_rpc_requires_same_audience_as_status_feed(self):
        self.assertIn("public.wesal_status_keys", EVENT)
        self.assertIn("k.viewer_hash = p_phone_hash", EVENT)
        self.assertIn("r.status = 'accepted'", EVENT)
        self.assertIn("public.wesal_blocks", EVENT)
        self.assertIn("'error', 'not_found'", EVENT)

    def test_social_rpc_filters_ineligible_status_ids_before_aggregation(self):
        self.assertIn("auth_token_hash = p_auth_token_hash", SOCIAL)
        self.assertIn("coalesce(cardinality(p_status_ids), 0) > 500", SOCIAL)
        self.assertIn("public.wesal_status_keys", SOCIAL)
        self.assertIn("r.status = 'accepted'", SOCIAL)
        self.assertIn("public.wesal_blocks", SOCIAL)
        self.assertIn("s.expires_at > now()", SOCIAL)

    def test_social_response_contract_and_owner_only_viewer_names_are_preserved(self):
        for field in ("status_id", "mine", "views", "likes", "liked_by_me", "viewers", "likers"):
            self.assertIn(field, SOCIAL)
        self.assertGreaterEqual(SOCIAL.count("s.owner_hash = p_phone_hash then coalesce"), 2)
        self.assertIn("'items', v_items", SOCIAL)

    def test_existing_definer_rpc_privileges_are_not_revoked_by_proposal(self):
        self.assertNotIn("REVOKE", SQL.upper())
        self.assertEqual(SQL.count("CREATE OR REPLACE FUNCTION"), 2)


if __name__ == "__main__":
    unittest.main()
