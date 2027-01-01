import io
import unittest
from unittest.mock import patch
import zipfile
from pathlib import Path
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'tools'))
import artemis_emulator as q


def node(text='', cls='android.widget.TextView', pkg=q.PACKAGE, bounds='[10,20][110,120]', enabled='true'):
    import xml.etree.ElementTree as ET
    return ET.Element('node', {'text': text, 'class':cls, 'package':pkg, 'bounds':bounds, 'enabled':enabled})


class EvidenceTests(unittest.TestCase):
    def test_timeout_distinguishes_stage_and_last_fixed_reason(self):
        lab=q.Lab('/unused')
        with patch.object(lab,'nodes',return_value=[]), patch.object(q.time,'monotonic',side_effect=[0,0,26]), patch.object(q.time,'sleep'):
            with self.assertRaisesRegex(q.GateError,'initial_memory: .*unique.*missing'):
                lab.wait(lambda n:q._node(n,text=q.EMPTY_MEMORY), stage='initial_memory')
        with patch.object(lab,'nodes',side_effect=q.GateError('foreground is not the exact Grim Lab activity')), patch.object(q.time,'monotonic',side_effect=[0,0,26]), patch.object(q.time,'sleep'):
            with self.assertRaisesRegex(q.GateError,'launch_button: .*foreground'):
                lab.wait(lambda n:q.tap_point(n,text='Chat with Grim'), stage='launch_button')

    def test_observer_receipt_requires_pinned_primitive_and_nonrelease(self):
        valid={'schema':1,'mode':'artemis_capture_primitive','upstream_revision':'351ca8422f7b5b54e80a9c1ce03a222e02415b6b','serial':q.SERIAL,'observer':'pass','artemis_engine':'not_run','width':1080,'height':2400,'pixel_sha256':'a'*64,'release_eligible':False}
        self.assertEqual(q.validate_observer_receipt(valid),valid)
        for bad in [dict(valid,serial='other'),dict(valid,upstream_revision='wrong'),dict(valid,release_eligible=True),dict(valid,artemis_engine='pass'),dict(valid,pixel_sha256='x'),dict(valid,width=0),dict(valid,raw_image='private')]:
            with self.assertRaises(q.GateError): q.validate_observer_receipt(bad)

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

    def test_model_free_negative_control_requires_exact_positive_observation(self):
        q.reject_wrong_memory([node(q.EXPECTED_MEMORY)])
        for bad in [[], [node(q.WRONG_MEMORY)], [node(q.EXPECTED_MEMORY,pkg='other.app')],
                    [node(q.EXPECTED_MEMORY),node(q.WRONG_MEMORY)],
                    [node(q.EXPECTED_MEMORY),node(q.WRONG_MEMORY,enabled='false')],
                    [node(q.EXPECTED_MEMORY),node(q.EXPECTED_MEMORY)]]:
            with self.assertRaises(q.GateError): q.reject_wrong_memory(bad)

    def test_negative_control_receipt_is_separate_and_nonrelease(self):
        class Fixture:
            def __init__(self, nodes): self.nodes=nodes
            def device(self,*args): return 'package:'+q.PACKAGE+'\n'
            def wait(self, predicate, *, stage):
                self.stage=stage
                return predicate(self.nodes)
        result=q.run_negative_control(Fixture([node(q.EXPECTED_MEMORY)]))
        self.assertEqual(result['negative_control_status'],'pass')
        self.assertEqual(result['case'],'grim-lab-wrong-expected-memory')
        self.assertEqual(result['artemis_engine'],'not_run')
        self.assertFalse(result['release_eligible'])
        with self.assertRaises(q.GateError): q.run_negative_control(Fixture([node(q.WRONG_MEMORY)]))
        self.assertEqual(q.negative_control_receipt('fail')['negative_control_status'],'fail')
        with self.assertRaises(q.GateError): q.negative_control_receipt('not_run')

    def test_unique_lab_node_and_safe_bounds(self):
        self.assertEqual(q.tap_point([node('Run locally')], text='Run locally'), (60,70))
        for bad in [[], [node('Run locally',pkg='other.app')], [node('Run locally',enabled='false')], [node('Run locally',bounds='[10,20][0,120]')], [node('Run locally'),node('Run locally')]]:
            with self.assertRaises(q.GateError): q.tap_point(bad,text='Run locally')

    def test_focus_queries_android_15_display_dump(self):
        lab=q.Lab('/unused')
        expected='  mCurrentFocus=Window{1 u0 '+q.COMPONENT+'}'
        with patch.object(lab, 'device', return_value=expected) as device:
            lab.focus()
            device.assert_called_once_with('shell','dumpsys','window','displays')
        with patch.object(lab, 'device', return_value='mCurrentFocus=Window{1 u0 other/.MainActivity}'):
            with self.assertRaises(q.GateError): lab.focus()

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
            def wait(self, predicate, *, stage):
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
