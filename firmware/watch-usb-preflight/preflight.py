"""Pure, transport-free HOLD gate for a hypothetical ROM-only ESP32-S3 preflight."""
import struct

SECURITY_INFO_COMMAND = 0x14
SECURITY_INFO_RESPONSE_LENGTH = 24  # 20-byte body + 4-byte ROM status
ESP32_S3_CHIP_ID = 9

def assess_security(security: bytes | None) -> str:
    """Accept exactly one SLIP-decoded response; do not expose sensitive raw values."""
    if not isinstance(security, bytes) or len(security) != 8 + SECURITY_INFO_RESPONSE_LENGTH:
        return "HOLD_RESPONSE"
    direction, command, size, _value = struct.unpack_from("<BBHI", security)
    if direction != 1 or command != SECURITY_INFO_COMMAND or size != SECURITY_INFO_RESPONSE_LENGTH:
        return "HOLD_RESPONSE"
    if security[-4:] != bytes(4):
        return "HOLD_RESPONSE"
    flags, crypt_cnt, key_purposes, chip_id, _eco = struct.unpack_from("<IB7sII", security, 8)
    if chip_id != ESP32_S3_CHIP_ID:
        return "HOLD_CHIP"
    # Deliberately stricter than parity: any non-zero security/provisioning
    # state stops this first-lab path. Unknown flag bits also fail closed.
    if flags:
        return "HOLD_SECURITY"
    if crypt_cnt or any(key_purposes):
        return "HOLD_CRYPTO"
    return "SECURITY_CLEAR"

def assess_metadata(security: bytes | None, jedec_id: bytes | None) -> str:
    """Both observations must be from one manually selected, uninterrupted ROM session."""
    security_result = assess_security(security)
    if security_result != "SECURITY_CLEAR":
        return security_result
    if not isinstance(jedec_id, bytes) or len(jedec_id) != 3:
        return "HOLD_CAPACITY"
    manufacturer, kind, capacity = jedec_id
    # The pinned serial-flasher capacity map lists 0x19 and 0x39 as 32 MiB.
    # Reject unknown/missing identity instead of falling back to a size default.
    if manufacturer in (0, 0xff) or kind in (0, 0xff) or capacity not in (0x19, 0x39):
        return "HOLD_CAPACITY"
    return "METADATA_ONLY"  # NOT a board identity, backup, or authorization to write.
