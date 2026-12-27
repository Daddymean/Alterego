import struct
import unittest
from preflight import assess_metadata

def frame(flags=0, crypt=0, purposes=bytes(7), chip=9, eco=0, status=bytes(4)):
    payload = struct.pack("<IB7sII", flags, crypt, purposes, chip, eco) + status
    return struct.pack("<BBHI", 1, 0x14, len(payload), 0) + payload

class PreflightTests(unittest.TestCase):
    def test_safe_metadata_only(self):
        self.assertEqual(assess_metadata(frame(), bytes.fromhex("ef4019")), "METADATA_ONLY")
        self.assertEqual(assess_metadata(frame(), bytes.fromhex("ef4039")), "METADATA_ONLY")
    def test_flash_counter_never_infer_from_key_purpose(self):
        for cnt in range(1, 8):
            self.assertEqual(assess_metadata(frame(crypt=cnt), bytes.fromhex("ef4019")), "HOLD_CRYPTO")
        self.assertEqual(assess_metadata(frame(purposes=b"\x01"+bytes(6)), bytes.fromhex("ef4019")), "HOLD_CRYPTO")
    def test_flags_hold(self):
        for bit in range(32):
            self.assertEqual(assess_metadata(frame(flags=1<<bit), bytes.fromhex("ef4019")), "HOLD_SECURITY")
    def test_wrong_chip(self):
        self.assertEqual(assess_metadata(frame(chip=2), bytes.fromhex("ef4019")), "HOLD_CHIP")
    def test_capacity(self):
        for cap in (None,b"",b"\xef\x40",bytes.fromhex("ef4018"),bytes.fromhex("ff4019"),bytes.fromhex("ef0019"),bytes.fromhex("ef4019ff")):
            self.assertEqual(assess_metadata(frame(),cap), "HOLD_CAPACITY")
    def test_invalid_frames(self):
        f=frame()
        for bad in (None, f[:-1],f+b"\x00",b"\x00"+f[1:],f[:1]+b"\x13"+f[2:],f[:2]+b"\x17\x00"+f[4:],frame(status=b"\x01\x09\x00\x00"),frame(status=b"\x00\x00\x00\x01")):
            self.assertEqual(assess_metadata(bad,bytes.fromhex("ef4019")), "HOLD_RESPONSE")

if __name__ == "__main__":
    unittest.main()
