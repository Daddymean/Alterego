import sys
import unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'tools'))
import artemis_observer as o

class ObserverGuardTests(unittest.TestCase):
    def test_only_one_precise_capture_command(self):
        g=o.CaptureGuard('/sdk/adb')
        capture=['/sdk/adb','-H','127.0.0.1','-P','5037','-s','emulator-5554','exec-out','screencap','-p']
        with self.assertRaises(PermissionError): g('subprocess.Popen',('/sdk/adb',capture,None,None))
        g.armed=True
        g('subprocess.Popen',('/sdk/adb',capture,None,None))
        self.assertEqual(g.captures,1)
        with self.assertRaises(PermissionError): g('subprocess.Popen',('/sdk/adb',capture,None,None))
    def test_no_other_device_command_or_socket(self):
        for cmd in [['/sdk/adb','install','helper.apk'],['/sdk/adb','-s','other','exec-out','screencap','-p']]:
            g=o.CaptureGuard('/sdk/adb'); g.armed=True
            with self.assertRaises(PermissionError): g('subprocess.Popen',('/sdk/adb',cmd,None,None))
        for event in ['socket.connect','socket.bind','socket.sendto','os.system','os.exec','os.posix_spawn']:
            g=o.CaptureGuard('/sdk/adb')
            with self.assertRaises(PermissionError): g(event,())
            self.assertEqual(g.denied,1)
            self.assertEqual(g.denied_event,event)
    def test_failure_receipt_discloses_only_fixed_stage_event(self):
        g=o.CaptureGuard('/sdk/adb')
        with self.assertRaises(PermissionError):
            g('subprocess.Popen',('/private/path',['/private/path','secret'],None,None))
        r=o.failure_receipt('import',PermissionError('private details'),g)
        self.assertEqual(r['stage'],'import')
        self.assertEqual(r['denied_event'],'subprocess.Popen')
        self.assertEqual(r['captures'],0)
        self.assertNotIn('private',str(r))
        self.assertEqual(r['observer'],'fail')

    def test_no_helper_attach(self):
        with self.assertRaises(PermissionError): o.NoHelper().attach('emulator-5554')
    def test_receipt_claims_only_capture_primitive(self):
        r=o.receipt(1080,2400,'a'*64)
        self.assertEqual(r['observer'],'pass')
        self.assertEqual(r['artemis_engine'],'not_run')
        self.assertFalse(r['release_eligible'])
        for dims in [(0,2400),(1080,4097)]:
            with self.assertRaises(ValueError): o.receipt(*dims,'a'*64)
        with self.assertRaises(ValueError): o.receipt(1080,2400,'invalid')
