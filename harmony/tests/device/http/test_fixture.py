"""Static staging contracts. Builds and device operations are intentionally excluded."""
from ipaddress import IPv4Address
import json
from pathlib import Path
import tempfile
import unittest

from fixture.build import origin_for, stage, validate_ca


class FixtureStageTest(unittest.TestCase):
    def test_address_requires_local_ipv4_and_explicit_valid_port(self):
        for address in ('127.0.0.1', '10.1.2.3', '172.16.1.2', '192.168.1.3'):
            self.assertEqual(origin_for(address, 8443), f'https://{address}:8443')
        for address in ('fixture.example', '8.8.8.8', '172.32.0.1', str(IPv4Address(0)),
                        '::1', '192.168.0.1/path', '192.168.0.1@127.0.0.1'):
            with self.subTest(address=address), self.assertRaises(ValueError):
                origin_for(address, 8443)
        for port in (0, 65536):
            with self.assertRaises(ValueError):
                origin_for('127.0.0.1', port)

    def test_ca_validation_rejects_extra_material_and_invalid_der(self):
        pem = b'-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n'
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp, 'test.pem')
            for contents in (pem, pem * 2, pem + b'-----BEGIN PRIVATE KEY-----\n'):
                path.write_bytes(contents)
                with self.assertRaises((ValueError, OSError)):
                    validate_ca(path)

    def test_staged_project_has_its_own_entry_and_bound_origin(self):
        with tempfile.TemporaryDirectory() as temp:
            project = Path(temp)
            origin = origin_for('192.168.11.22', 8443)
            stage(project, origin, b'staging test bytes')
            manifest = json.loads((project / 'entry/src/main/module.json5').read_text())['module']
            app = json.loads((project / 'AppScope/app.json5').read_text())['app']
            self.assertEqual(app['bundleName'], 'org.dzhz.test.httpfixture')
            self.assertEqual(manifest['requestPermissions'], [{'name': 'ohos.permission.INTERNET'}])
            self.assertEqual(manifest['mainElement'], 'EntryAbility')
            self.assertEqual(manifest['abilities'][0]['srcEntry'], './ets/entryability/EntryAbility.ets')
            entry = project / 'entry/src/main'
            self.assertIn(f'"{origin}"', (entry / 'ets/pages/fixture-config.ts').read_text())
            self.assertIn(f'"{origin}"', (entry / 'cpp/fixture_config.h').read_text())
            self.assertEqual((entry / 'resources/rawfile/fixture-ca.pem').read_bytes(), b'staging test bytes')
            self.assertFalse(list(project.rglob('*.so')))
            self.assertFalse(list(project.rglob('*.hap')))
