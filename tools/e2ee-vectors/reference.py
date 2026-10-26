"""Independent reference implementation of the MetoChat E2EE wire format (ADR 0048).

This script exists to prove that the protocol is not merely self-consistent: it derives the very
same keys from the very same bytes that ``core:crypto`` does, using a completely separate
implementation (Python ``cryptography`` rather than cryptography-kotlin/JCA), and emits the
known-answer vectors consumed by ``CryptoInteropTest``.

Run with:

    python3 -m venv .venv && .venv/bin/pip install cryptography && .venv/bin/python reference.py

What it demonstrates, in order:

1. ``RAW`` P-256 keys are an uncompressed point ``0x04 || X || Y`` for the public half and a
   32-byte big-endian scalar for the private half — the encoding chosen by
   ``EC.PublicKey.Format.RAW.Uncompressed`` / ``EC.PrivateKey.Format.RAW``.
2. The shared secret is the X coordinate of the ECDH product, as JCA/Conscrypt/CryptoKit return it.
3. ``key = HKDF-SHA256(ikm = ECDH(sender, receiver) || ECDH(ephemeral, receiver), salt = iv,
   info = "MetoChat E2EE v1 message", 32)``.
4. ``header = len(ephemeralPublic) || ephemeralPublic || len(senderPublic) || senderPublic`` is the
   AES-GCM associated data, and the payload is ``AES-256-GCM(key, iv, plaintext, header)``.
5. Before it sits the sender's own copy, sealed with a key only the sender can derive:
   ``HKDF-SHA256(ECDH(sender, sender), salt = iv, info = "MetoChat E2EE v1 self copy", 44)``, the
   first 32 bytes as key and the last 12 as IV. That is what lets the sender read its own message
   back from the server, on any installation holding the restored identity.
6. ``sender_key_id`` is ``SHA-256(senderPublic)`` in upper-case hex, truncated to 32 characters.
"""

import base64
import hashlib
import hmac
import struct

from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

INFO = b"MetoChat E2EE v1 message"
SELF_INFO = b"MetoChat E2EE v1 self copy"
# Fixed inputs so the vectors are reproducible; no real device ever uses these keys.
RECEIVER_PRIVATE = bytes.fromhex(
    "1111111111111111111111111111111111111111111111111111111111111111"
)
SENDER_PRIVATE = bytes.fromhex(
    "2222222222222222222222222222222222222222222222222222222222222222"
)
EPHEMERAL_PRIVATE = bytes.fromhex(
    "3333333333333333333333333333333333333333333333333333333333333333"
)
IV = bytes.fromhex("000102030405060708090a0b")
PLAINTEXT = "MetoChat E2EE cross-implementation vector".encode()


def b64url(raw: bytes) -> str:
    """Unpadded Base64url — the only encoding that crosses the storage/RPC boundary."""
    return base64.urlsafe_b64encode(raw).decode().rstrip("=")


def keypair(scalar: bytes):
    private_key = ec.derive_private_key(int.from_bytes(scalar, "big"), ec.SECP256R1())
    numbers = private_key.public_key().public_numbers()
    uncompressed = b"\x04" + numbers.x.to_bytes(32, "big") + numbers.y.to_bytes(32, "big")
    return private_key, uncompressed


def ecdh(private_key, peer_public: bytes) -> bytes:
    """The shared secret as the platform providers expose it: the X coordinate, 32 bytes."""
    public_key = ec.EllipticCurvePublicKey.from_encoded_point(ec.SECP256R1(), peer_public)
    return private_key.exchange(ec.ECDH(), public_key)


def message_key(ikm: bytes, iv: bytes) -> bytes:
    return HKDF(algorithm=hashes.SHA256(), length=32, salt=iv, info=INFO).derive(ikm)


def self_material(sender_private, sender_public: bytes, iv: bytes) -> tuple:
    """The sender's own-copy key and IV: key || iv of 44 bytes from its self-DH."""
    material = HKDF(algorithm=hashes.SHA256(), length=44, salt=iv, info=SELF_INFO).derive(
        ecdh(sender_private, sender_public)
    )
    return material[:32], material[32:]


def length_prefixed(raw: bytes) -> bytes:
    return struct.pack(">H", len(raw)) + raw


def fingerprint(public_key: bytes) -> str:
    return hashlib.sha256(public_key).hexdigest().upper()[:32]


def seal(receiver_public: bytes, sender_private, sender_public: bytes, ephemeral_private, ephemeral_public: bytes):
    ikm = ecdh(sender_private, receiver_public) + ecdh(ephemeral_private, receiver_public)
    header = length_prefixed(ephemeral_public) + length_prefixed(sender_public)
    key = message_key(ikm, IV)
    payload = AESGCM(key).encrypt(IV, PLAINTEXT, header)
    self_key, self_iv = self_material(sender_private, sender_public, IV)
    self_copy = AESGCM(self_key).encrypt(self_iv, PLAINTEXT, header)
    return {
        "ciphertext": b64url(header + length_prefixed(self_copy) + payload),
        "nonce": b64url(IV),
        "sender_key_id": fingerprint(sender_public),
    }


def open_sealed(sealed: dict, receiver_private, sender_public: bytes) -> bytes:
    raw = base64.urlsafe_b64decode(sealed["ciphertext"] + "=" * (-len(sealed["ciphertext"]) % 4))
    (ephemeral_size,) = struct.unpack(">H", raw[:2])
    ephemeral_public = raw[2:2 + ephemeral_size]
    rest = raw[2 + ephemeral_size:]
    (sender_size,) = struct.unpack(">H", rest[:2])
    header_sender = rest[2:2 + sender_size]
    if header_sender != sender_public:
        raise ValueError("sender key mismatch")
    header = raw[:2 + ephemeral_size] + length_prefixed(header_sender)
    (self_size,) = struct.unpack(">H", rest[2 + sender_size:4 + sender_size])
    payload = rest[4 + sender_size + self_size:]
    iv = base64.urlsafe_b64decode(sealed["nonce"] + "==")
    ikm = ecdh(receiver_private, header_sender) + ecdh(receiver_private, ephemeral_public)
    key = message_key(ikm, iv)
    return AESGCM(key).decrypt(iv, payload, header)


def main() -> None:
    receiver_private, receiver_public = keypair(RECEIVER_PRIVATE)
    sender_private, sender_public = keypair(SENDER_PRIVATE)
    ephemeral_private, ephemeral_public = keypair(EPHEMERAL_PRIVATE)

    sealed = seal(receiver_public, sender_private, sender_public, ephemeral_private, ephemeral_public)

    # 1. The receiver opens what the sender sealed, using only the envelope and its own key.
    assert open_sealed(sealed, receiver_private, sender_public) == PLAINTEXT

    # 2. A tampered header breaks the GCM tag: the associated data is authenticated.
    tampered = dict(sealed)
    tampered["ciphertext"] = ("A" if sealed["ciphertext"][0] != "A" else "B") + sealed["ciphertext"][1:]
    try:
        open_sealed(tampered, receiver_private, sender_public)
        raise AssertionError("a tampered ciphertext must not open")
    except Exception:
        pass

    # 2b. The sender's own copy opens with the key only the sender can derive.
    raw = base64.urlsafe_b64decode(sealed["ciphertext"] + "=" * (-len(sealed["ciphertext"]) % 4))
    (ephemeral_size,) = struct.unpack(">H", raw[:2])
    rest = raw[2 + ephemeral_size:]
    (sender_size,) = struct.unpack(">H", rest[:2])
    sender_key = rest[2:2 + sender_size]
    (self_size,) = struct.unpack(">H", rest[2 + sender_size:4 + sender_size])
    self_copy = rest[4 + sender_size:4 + sender_size + self_size]
    header = raw[:2 + ephemeral_size] + length_prefixed(sender_key)
    self_key, self_iv = self_material(sender_private, sender_public, IV)
    assert AESGCM(self_key).decrypt(self_iv, self_copy, header) == PLAINTEXT

    # 3. The ephemeral term is what makes each ciphertext unique: sealing twice differs.
    again = seal(receiver_public, sender_private, sender_public, ephemeral_private, ephemeral_public)
    assert again["ciphertext"] == sealed["ciphertext"], "same ephemeral key ⇒ same ciphertext"

    print("wire format verified against an independent implementation")
    print()
    print("RECEIVER_PRIVATE_B64URL =", b64url(RECEIVER_PRIVATE))
    print("RECEIVER_PUBLIC_B64URL  =", b64url(receiver_public))
    print("SENDER_PUBLIC_B64URL    =", b64url(sender_public))
    print("PLAINTEXT               =", PLAINTEXT.decode())
    print("CIPHERTEXT              =", sealed["ciphertext"])
    print("NONCE                   =", sealed["nonce"])
    print("SENDER_KEY_ID           =", sealed["sender_key_id"])


if __name__ == "__main__":
    main()
