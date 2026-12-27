"""Transport-free HOLD evidence gate for the exact GHOST #52 app candidate.

No device access, writes, restore or flash permission. Input streams must come
from two independently captured, local readbacks on the same selected board.
The caller still must prove this provenance and physical recovery separately.
"""
from dataclasses import dataclass
import hashlib
import hmac

FLASH_BYTES = 32 * 1024 * 1024
HEADER_BYTES = 0x9000
TABLE_OFFSET = 0x8000
TABLE_LENGTH = 0xC00  # ESP-IDF gen_esp32part v5.5.2 binary length
BOOT_LENGTH = 0x5200
TABLE_SHA256 = "7f00b6c042a89b15b0cac534f82ed988caf29278ff5700b0c511eb1b5bb7c820"
BOOT_SHA256 = "df5db7f9c69d787318ed1f3eaeb159249e5a66a69c2ff177f69665efb55c4430"
FIRMWARE_SHA256 = "f63fff43a37cfaa8ed8f8405e7d209ce8940637339425de2f0685ee79ce17545"

@dataclass(frozen=True)
class Evidence:
    status: str
    backups_match: bool = False
    table_matches: bool = False
    backup_sha256: str | None = None

class _LengthError(Exception):
    pass

def _read_image(stream):
    h = hashlib.sha256()
    header = bytearray()
    remaining = FLASH_BYTES
    while remaining:
        request = min(remaining, 64 * 1024)
        block = stream.read(request)
        if not isinstance(block, (bytes, bytearray, memoryview)):
            raise OSError("invalid stream")
        if not block or len(block) > request:
            raise _LengthError
        h.update(block)
        if len(header) < HEADER_BYTES:
            header.extend(block[:HEADER_BYTES - len(header)])
        remaining -= len(block)
    extra = stream.read(1)
    if not isinstance(extra, (bytes, bytearray, memoryview)):
        raise OSError("invalid stream")
    if extra:
        raise _LengthError
    return h.hexdigest(), header

def evaluate_backups(first, second, *, metadata_verified, independent_readbacks):
    """Compare two 32MiB captures, only emit status and digest.

    The flags are assertions from a separately verified device/session layer,
    not a claim that these checks independently establish chip identity,
    security state, read independence, or safe restore. Every outcome is HOLD.
    """
    if metadata_verified is not True:
        return Evidence("HOLD_METADATA")
    if independent_readbacks is not True or first is second:
        return Evidence("HOLD_READBACK_PROVENANCE")
    try:
        digest1, hdr1 = _read_image(first)
        digest2, hdr2 = _read_image(second)
    except _LengthError:
        return Evidence("HOLD_LENGTH")
    except (OSError, ValueError, TypeError, AttributeError):
        return Evidence("HOLD_READ_ERROR")
    if not hmac.compare_digest(digest1, digest2) or hdr1 != hdr2:
        return Evidence("HOLD_BACKUPS_DIFFER")
    table = hdr1[TABLE_OFFSET:TABLE_OFFSET + TABLE_LENGTH]
    tail = hdr1[TABLE_OFFSET + TABLE_LENGTH:HEADER_BYTES]
    if (not hmac.compare_digest(hashlib.sha256(table).hexdigest(), TABLE_SHA256)
            or any(x != 0xff for x in tail)):
        return Evidence("HOLD_TABLE_NOT_MATCHED", True, False, digest1)
    boot = hdr1[:BOOT_LENGTH]
    # ESP32-S3 bootloader offset=0. Do not assume a different bootloader
    # is safe just because its table matches; no signature-area data allowed.
    if (not hmac.compare_digest(hashlib.sha256(boot).hexdigest(), BOOT_SHA256)
            or any(x != 0xff for x in hdr1[BOOT_LENGTH:TABLE_OFFSET])):
        return Evidence("HOLD_BOOTLOADER_NOT_MATCHED", True, True, digest1)
    return Evidence("HOLD_RECOVERY_REVIEW", True, True, digest1)
