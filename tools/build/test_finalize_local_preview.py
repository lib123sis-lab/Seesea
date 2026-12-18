#!/usr/bin/env python3
"""Host-only tests: mock signer/auditor, never generate deployable APK."""
import contextlib
import hashlib
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import finalize_local_preview as final

HEAD = 'f' * 40

class FinalizeTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(prefix='penguin-finalize-')
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        repo = self.root / 'repo'
        (repo / 'tools/build').mkdir(parents=True)
        (repo / 'tools/ci').mkdir(parents=True)
        (repo / 'tools/build/sign_apk.py').write_bytes(b'# synthetic\n')
        (repo / 'tools/ci/audit_cloud_apk.py').write_bytes(b'# synthetic\n')
        self.repo = repo
        self.apk = self.root / 'input.apk'
        self.apk.write_bytes(b'synthetic intermediate')
        self.key = self.root / 'private-key.p12'
        self.key.write_bytes(b'synthetic')
        self.password = self.root / 'pwd.txt'
        self.password.write_text('synthetic')
        self.evidence = self.root / 'result.json'
        self.output = self.root / 'private-preview.apk'
        self.save_evidence()

    def save_evidence(self, *, head=HEAD, digest=None):
        self.evidence.write_text(json.dumps({
            'exitCode': 0, 'sourceCommit': head, 'sourceDirty': False, 'versionName': '0.6.0',
            'artifacts': [{'path': str(self.apk), 'bytes': self.apk.stat().st_size,
                           'sha256': digest if digest is not None else final.digest(self.apk)}],
        }))

    def argv(self):
        return ['--intermediate', str(self.apk), '--evidence', str(self.evidence),
                '--output', str(self.output), '--build-tools', str(self.root / 'sdk'),
                '--keystore', str(self.key), '--password-file', str(self.password),
                '--alias', 'private', '--repo-root', str(self.repo)]

    def git(self, command, **kwargs):
        return HEAD + '\n' if command[-2:] == ['rev-parse', 'HEAD'] else ''

    def fake_steps(self, command, **kwargs):
        if 'sign_apk.py' in command[1]:
            Path(command[3]).write_bytes(b'synthetic signed contents')
        return subprocess.CompletedProcess(command, 0)

    def test_good_evidence_runs_both_gates_before_exposing_apk(self):
        with patch.object(final.subprocess, 'check_output', side_effect=self.git), \
             patch.object(final.subprocess, 'run', side_effect=self.fake_steps) as steps, \
             contextlib.redirect_stdout(io.StringIO()):
            final.main(self.argv())
        self.assertEqual(steps.call_count, 2)
        self.assertEqual(self.output.read_bytes(), b'synthetic signed contents')

    def test_old_version_can_be_checked_and_reported(self):
        output = io.StringIO()
        with patch.object(final.subprocess, 'check_output', side_effect=self.git), \
             patch.object(final.subprocess, 'run', side_effect=self.fake_steps) as steps, \
             contextlib.redirect_stdout(output):
            final.main(self.argv() + ['--expected-version-code', '512'])
        audit = steps.call_args_list[1].args[0]
        self.assertEqual(audit[audit.index('--expected-version-code') + 1], '512')
        self.assertEqual(json.loads(output.getvalue())['versionCode'], 512)

    def test_audit_failure_does_not_expose_output(self):
        def steps(command, **kwargs):
            if 'audit_cloud_apk.py' in command[1]:
                raise subprocess.CalledProcessError(1, command)
            return self.fake_steps(command, **kwargs)
        with patch.object(final.subprocess, 'check_output', side_effect=self.git), \
             patch.object(final.subprocess, 'run', side_effect=steps):
            with self.assertRaises(subprocess.CalledProcessError):
                final.main(self.argv())
        self.assertFalse(self.output.exists())

    def test_stale_source_commit_fails_before_signing(self):
        self.save_evidence(head='0'*40)
        with patch.object(final.subprocess, 'check_output', side_effect=self.git), \
             patch.object(final.subprocess, 'run') as signer:
            with self.assertRaises(SystemExit):
                final.main(self.argv())
        signer.assert_not_called()
        self.assertFalse(self.output.exists())

    def test_intermediate_changed_since_build_fails(self):
        self.save_evidence(digest='a'*64)
        with patch.object(final.subprocess, 'check_output', side_effect=self.git), \
             patch.object(final.subprocess, 'run') as signer:
            with self.assertRaises(SystemExit):
                final.main(self.argv())
        signer.assert_not_called()

    def test_existing_file_is_not_overwritten(self):
        self.output.write_bytes(b'important existing apk')
        with patch.object(final.subprocess, 'run') as signer:
            with self.assertRaises(SystemExit):
                final.main(self.argv())
        signer.assert_not_called()
        self.assertEqual(self.output.read_bytes(), b'important existing apk')

    def test_keys_inside_repository_are_rejected(self):
        self.key = self.repo / 'accidental-private.p12'
        self.key.write_bytes(b'synthetic')
        with patch.object(final.subprocess, 'run') as signer:
            with self.assertRaises(SystemExit):
                final.main(self.argv())
        signer.assert_not_called()

    def test_dirty_worktree_cannot_sign(self):
        def dirty_git(command, **kwargs):
            return HEAD + '\n' if command[-2:] == ['rev-parse', 'HEAD'] else ' M settings.json\n'
        with patch.object(final.subprocess, 'check_output', side_effect=dirty_git), \
             patch.object(final.subprocess, 'run') as signer:
            with self.assertRaises(SystemExit):
                final.main(self.argv())
        signer.assert_not_called()

if __name__ == '__main__':
    unittest.main()
