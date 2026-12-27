import hashlib
import io
import struct
import unittest
from unittest.mock import patch
from backup_evidence import evaluate_backups, Evidence

FLASH = 32 * 1024 * 1024

def table():
    def entry(t, st, off, size, name):
        return struct.pack("<HBBII16sI",0x50AA,t,st,off,size,name.encode(),0)
    data=entry(1,2,0x9000,0x6000,"nvs")+entry(1,1,0xf000,0x1000,"phy_init")+entry(0,0,0x10000,0x100000,"factory")
    data += b"\xeb\xeb"+b"\xff"*14+hashlib.md5(data).digest()
    return data.ljust(0x1000,b"\xff")

def fixture():
    # Synthetic image only. The bootloader marker is not a valid bootloader.
    b=bytearray(b"\xff")*FLASH
    boot=b"synthetic - do not flash"
    b[:len(boot)]=boot
    b[0x8000:0x9000]=table()
    return bytes(b)

class GateTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.image = fixture()
    def run_gate(self, first, second, **kwargs):
        return evaluate_backups(io.BytesIO(first),io.BytesIO(second),
            metadata_verified=kwargs.get("metadata_verified",True),
            independent_readbacks=kwargs.get("independent_readbacks",True))
    def test_table_is_built_exactly(self):
        self.assertEqual(hashlib.sha256(table()[:0xc00]).hexdigest(),
            "7f00b6c042a89b15b0cac534f82ed988caf29278ff5700b0c511eb1b5bb7c820")
    def test_matching_backups_do_not_authorize_flash(self):
        r=self.run_gate(self.image,self.image)
        self.assertEqual(r.status,"HOLD_BOOTLOADER_NOT_MATCHED")
        self.assertTrue(r.backups_match)
        self.assertTrue(r.table_matches)
        self.assertEqual(r.backup_sha256,hashlib.sha256(self.image).hexdigest())
    def test_exact_bootloader_evidence_stays_hold(self):
        # Substitute a synthetic boot digest ONLY in this test; no production
        # parameter permits accepting an alternative bootloader.
        with patch("backup_evidence.BOOT_SHA256", hashlib.sha256(self.image[:0x5200]).hexdigest()):
            r=self.run_gate(self.image,self.image)
            self.assertEqual(r.status,"HOLD_RECOVERY_REVIEW")
            self.assertTrue(r.backups_match and r.table_matches)
            bad=bytearray(self.image);bad[0x5200]=0
            self.assertEqual(self.run_gate(bad,bad).status,"HOLD_BOOTLOADER_NOT_MATCHED")
    def test_changed_backup(self):
        other=bytearray(self.image); other[-1]=0
        r=self.run_gate(self.image,other)
        self.assertEqual(r.status,"HOLD_BACKUPS_DIFFER")
        self.assertIsNone(r.backup_sha256)
    def test_missing_metadata(self):
        self.assertEqual(self.run_gate(self.image,self.image,metadata_verified=False).status,"HOLD_METADATA")
    def test_no_independent_readbacks(self):
        self.assertEqual(self.run_gate(self.image,self.image,independent_readbacks=False).status,"HOLD_READBACK_PROVENANCE")
    def test_truncated_and_extra(self):
        for data in (self.image[:-1],self.image+b"x"):
            self.assertEqual(self.run_gate(data,data).status,"HOLD_LENGTH")
    def test_incompatible_table_and_tail(self):
        for offset in (0x8000+4,0x8000+0xc00):
            bad=bytearray(self.image); bad[offset]^=1
            r=self.run_gate(bad,bad)
            self.assertEqual(r.status,"HOLD_TABLE_NOT_MATCHED")
            self.assertFalse(r.table_matches)
    def test_same_stream_is_not_independent(self):
        same=io.BytesIO(self.image)
        self.assertEqual(evaluate_backups(same,same,metadata_verified=True,independent_readbacks=True).status,"HOLD_READBACK_PROVENANCE")
    def test_stream_failure_is_not_evidence(self):
        class Broken:
            def read(self, n): raise OSError("secret must not appear in output")
        self.assertEqual(evaluate_backups(Broken(),io.BytesIO(self.image),metadata_verified=True,independent_readbacks=True).status,"HOLD_READ_ERROR")

if __name__=="__main__":
    unittest.main()
