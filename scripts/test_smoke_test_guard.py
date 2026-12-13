#!/usr/bin/env python3
"""Safety tests: the live Supabase smoke test must never target production."""

import importlib.util
import pathlib
import unittest

SCRIPT = pathlib.Path(__file__).with_name("smoke_test_supabase.py")
spec = importlib.util.spec_from_file_location("smoke_test_supabase", SCRIPT)
assert spec and spec.loader
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)


class SmokeTestTargetGuardTest(unittest.TestCase):
    def test_requires_explicit_write_opt_in(self):
        with self.assertRaisesRegex(ValueError, "ALLOW_WRITES"):
            smoke.validate_test_target("https://testref.supabase.co", "testref", "anon", False)

    def test_requires_all_test_credentials(self):
        with self.assertRaisesRegex(ValueError, "URL, project ref, and anon key"):
            smoke.validate_test_target("", "", "", True)

    def test_url_must_match_project_ref(self):
        with self.assertRaisesRegex(ValueError, "host must match"):
            smoke.validate_test_target("https://other.supabase.co", "testref", "anon", True)

    def test_production_ref_is_always_rejected(self):
        with self.assertRaisesRegex(ValueError, "production Supabase project is forbidden"):
            smoke.validate_test_target(
                "https://rwxfdtlsllzdgxrujcsb.supabase.co",
                "rwxfdtlsllzdgxrujcsb",
                "anon",
                True,
            )

    def test_isolated_https_target_is_accepted(self):
        smoke.validate_test_target("https://testref.supabase.co", "testref", "anon", True)


if __name__ == "__main__":
    unittest.main()
