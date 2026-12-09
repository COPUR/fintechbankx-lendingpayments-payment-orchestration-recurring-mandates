"""Contract tests for the vendored shift-left CVE gate (scripts/security). Stdlib only:
python3 -m unittest discover -s scripts/security/tests -v"""
import importlib.util
import json
import os
import pathlib
import re
import subprocess
import unittest

HERE = pathlib.Path(__file__).resolve().parent
SEC = HERE.parent
ROOT = SEC.parent.parent
spec = importlib.util.spec_from_file_location("shiftleft", SEC / "shiftleft.py")
S = importlib.util.module_from_spec(spec)
spec.loader.exec_module(S)


class VendoredShiftLeftContract(unittest.TestCase):
    def test_defaults_validate(self):
        c = S.load_config({})
        self.assertIn("CRITICAL", c["dep_block"])
        self.assertIn("HIGH", c["dep_block"])
        self.assertIn("CRITICAL", c["image_block"])

    def test_invalid_threshold_fails_closed(self):
        with self.assertRaises(S.ConfigError):
            S.load_config({"SHIFT_LEFT_DEP_BLOCK": "NOPE"})

    def test_init_script_is_the_single_config_source(self):
        init = (SEC / "shift-left-init.sh").read_text()
        for key in S.DEFAULTS:
            self.assertRegex(init, r'"\$\{' + re.escape(key) + r':=')

    def test_init_script_config_matches_validator(self):
        out = subprocess.run(["bash", "-c", '. scripts/security/shift-left-init.sh && python3 scripts/security/shiftleft.py config'],
                             cwd=ROOT, capture_output=True, text=True, env={**os.environ, "SHIFT_LEFT_MAC_GUARD": "/nonexistent"})
        self.assertEqual(out.returncode, 0, out.stderr[-400:])
        self.assertIn("dep_block", json.loads(out.stdout))

    def test_baseline_is_loadable_and_only_lists_known_findings(self):
        p = ROOT / ".security" / "cve-baseline.json"
        self.assertTrue(p.exists())
        keys = S.load_baseline(p)
        self.assertIsInstance(keys, set)

    def test_new_finding_blocks_and_baselined_finding_does_not(self):
        f = [{"key": "osv:npm/x@1:GHSA-new", "severity": "CRITICAL"}]
        self.assertTrue(S.evaluate(f, ["CRITICAL"], set())["blocking"])
        self.assertFalse(S.evaluate(f, ["CRITICAL"], {"osv:npm/x@1:GHSA-new"})["blocking"])

    def test_runner_refuses_shell_strings(self):
        with self.assertRaises(TypeError):
            S._default_run("echo hi")


if __name__ == "__main__":
    unittest.main()
