import io
import unittest
import zipfile
from pathlib import Path
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'tools'))
import artemis_emulator as q


def node(text='', cls='android.widget.TextView', pkg=q.PACKAGE, bounds='[10,20][110,120]', enabled='true'):
    import xml.etree.ElementTree as ET
    return ET.Element('node', {'text': text, 'class':cls, 'package':pkg, 'bounds':bounds, 'enabled':enabled})


class EvidenceTests(unittest.TestCase):
    def test_adb_install_status(self):
        for good in ['Success\n','Performing Streamed Install\nSuccess\n','Performing Push Install\r\nSuccess\r\n']:
            q.require_install_success(good)
        for bad in ['', 'Success but invalid','Performing Streamed Install\nFailure [INSTALL_FAILED_INVALID_APK]','Success\nFailure','unrecognized noise\nSuccess']:
            with self.assertRaises(q.GateError): q.require_install_success(bad)

    def test_exact_memory_and_negative_control(self):
        listing = node(q.EXPECTED_MEMORY)
        q.assert_memory([listing])
        for bad in [[], [node(q.EXPECTED_MEMORY.replace('blue teapot','red teapot'))], [node(q.EXPECTED_MEMORY,pkg='other.app')], [listing,listing]]:
            with self.assertRaises(q.GateError): q.assert_memory(bad)

    def test_unique_lab_node_and_safe_bounds(self):
        self.assertEqual(q.tap_point([node('Run locally')], text='Run locally'), (60,70))
        for bad in [[], [node('Run locally',pkg='other.app')], [node('Run locally',enabled='false')], [node('Run locally',bounds='[10,20][0,120]')], [node('Run locally'),node('Run locally')]]:
            with self.assertRaises(q.GateError): q.tap_point(bad,text='Run locally')

    def test_focus_fail_closed(self):
        q.require_focus('  mCurrentFocus=Window{1 u0 '+q.COMPONENT+'}')
        for bad in ['', 'mCurrentFocus=null', 'mCurrentFocus=Window{1 u0 com.other/.MainActivity}', 'mCurrentFocus=Window{1 u0 '+q.COMPONENT+'}\nmCurrentFocus=Window{2 u0 other/.MainActivity}']:
            with self.assertRaises(q.GateError): q.require_focus(bad)

    def test_only_single_named_emulator_and_exact_package(self):
        q.require_devices('List of devices attached\nemulator-5554\tdevice\n')
        for bad in ['List of devices attached\n', 'List of devices attached\nemulator-5554\toffline\n', 'List of devices attached\nemulator-5554\tdevice\nUSB123\tdevice\n']:
            with self.assertRaises(q.GateError): q.require_devices(bad)
        q.require_packages('', installed=False)
        q.require_packages('package:'+q.PACKAGE+'\n', installed=True)
        with self.assertRaises(q.GateError): q.require_packages('package:'+q.PACKAGE+'\npackage:other.app\n',installed=True)

    def test_no_live_claim_from_missing_or_failed_assertions(self):
        self.assertEqual(q.receipt([], 'not_run')['device_status'],'not_run')
        with self.assertRaises(q.GateError): q.receipt([], 'pass')
        r=q.receipt(list(q.ASSERTIONS),'pass')
        self.assertTrue(r['device_status']=='pass' and r['release_eligible'] is False and r['artemis_engine']=='not_run')
        self.assertEqual(q.receipt(list(q.ASSERTIONS[:-1]),'fail')['device_status'],'fail')

    def test_egress_boundary(self):
        q.require_loopback(['lo'], 'Iface Destination Gateway Flags\n')
        with self.assertRaises(q.GateError): q.require_loopback(['lo','eth0'],'Iface Destination Gateway Flags\n')
        with self.assertRaises(q.GateError): q.require_loopback(['lo'],'Iface Destination Gateway Flags\neth0 00000000 00000000 0003\n')

class SyntheticSequenceTests(unittest.TestCase):
    def test_wrong_restart_listing_cannot_pass(self):
        class Fixture:
            def __init__(self, corrupt):
                self.saved=False; self.restarted=False; self.corrupt=corrupt
            def preflight(self): pass
            def install(self, apk): pass
            def launch_grim(self): pass
            def command(self, value):
                self.command_value=value
                if value.startswith('/remember'): self.saved=True
            def wait(self, predicate):
                if not self.saved: text=q.EMPTY_MEMORY
                elif self.command_value.startswith('/remember'): text='Saved locally under lab. Use /forget lab to remove it.'
                elif self.restarted and self.corrupt: text=q.EXPECTED_MEMORY.replace('blue teapot','red teapot')
                else: text=q.EXPECTED_MEMORY
                return predicate([node(text)])
            def stop(self): self.restarted=True
            def device(self,*args): return 'package:'+q.PACKAGE+'\n'
        good=[]; q.run(Fixture(False),None,good)
        self.assertEqual(tuple(good),q.ASSERTIONS)
        bad=[]
        with self.assertRaises(q.GateError): q.run(Fixture(True),None,bad)
        self.assertNotIn('restart_memory_exact',bad)
        self.assertEqual(q.receipt(bad,'fail')['device_status'],'fail')

if __name__ == '__main__': unittest.main()
