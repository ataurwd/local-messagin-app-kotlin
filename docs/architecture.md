# Offline Connect — Architecture & Protocol Specification

## 1. Hybrid Identity Model

Every Android installation bootstraps a permanent local identity on first launch with zero Internet dependency:

| Field | Format / Example | Notes |
| --- | --- | --- |
| `userId` | `usr_<16-hex-or-uuid>` (e.g. `usr_8f29a12c...`) | Permanent across offline & online modes; never mutated upon registration |
| `deviceId` | `dev_<12-hex-or-uuid>` (e.g. `dev_91ac32...`) | Unique per physical installation; multiple devices can link to one `userId` |
| `displayName` | UTF-8 string | Local display name |
| `username` | `@handle` (nullable until online registration) | Unique online discovery handle |
| `signingPublicKey` | Base64 Ed25519 (32 bytes) | Used for identity verification, QR pairing, and MeshEnvelope signing |
| `identityPublicKey` | Base64 X25519 (32 bytes) | Used for Diffie-Hellman key agreement |
| `keyFingerprint` | `SHA-256(signingPublicKey \|\| identityPublicKey)` | Displayed as 12 human-readable groups for out-of-band / QR verification |

### Private Key Custody
- Private keys (`Ed25519`, `X25519`) are wrapped using an **Android Keystore AES-256-GCM Master Key** (hardware-backed TEE/StrongBox when available).
- Private keys are **never** transmitted to the NestJS backend or any peer device.

---

## 2. End-to-End Encryption (E2EE) Wire Format

Offline Connect uses standard, reviewed cryptographic primitives (no custom ciphers):

1. **Key Agreement**: X25519 (sender identity + ephemeral key against recipient identity + signed pre-key) combined with `HKDF-SHA256` to derive a 32-byte `rootKey` and directional `chainKey`.
2. **Symmetric Ratchet**: Every outgoing message advances `chainKey` via `HMAC-SHA256`:
   - `messageKey = HMAC-SHA256(chainKey, 0x01)`
   - `nextChainKey = HMAC-SHA256(chainKey, 0x02)`
3. **Authenticated Encryption**: `AES-256-GCM` with a unique 96-bit random IV (`nonce`) and Additional Authenticated Data (`AAD`):
   ```text
   AAD = UTF8(messageId + "|" + senderId + "|" + recipientId + "|" + conversationId + "|" + sequenceNumber + "|" + createdAt)
   ```
4. **Envelope Signature**: Sender signs the canonical message digest (`SHA-256(encryptedPayload || nonce || AAD)`) with its `Ed25519` private key.
5. **Replay Protection**: Per-session monotonic sequence numbers plus a bounded seen-`messageId` deduplication index.

---

## 3. Multi-Hop Mesh Routing Specification

Offline Connect implements an independent **Store-and-Forward + Binary Spray-and-Wait** mesh routing engine above the transport abstraction (`Nearby Connections`, `Wi-Fi Direct`, `BLE`).

### 3.1 MeshEnvelope Wire Schema (JSON / UTF-8 framed)

```json
{
  "envelopeId": "env_a1b2c3d4...",
  "messageId": "550e8400-e29b-41d4-a716-446655440000",
  "envelopeType": "MESSAGE | DELIVERY_ACK",
  "senderId": "usr_8f29a12...",
  "recipientId": "usr_3d91e04...",
  "senderSigningPublicKey": "<base64-ed25519-pub>",
  "encryptedPayload": "<base64-aes-256-gcm-ciphertext>",
  "nonce": "<base64-12-byte-iv>",
  "ratchetHeader": "<base64-json-header>",
  "createdAt": 1764930000000,
  "ttlSeconds": 86400,
  "expiresAt": 1765016400000,
  "hopCount": 0,
  "maxHops": 6,
  "sprayCopies": 4,
  "immutableSignature": "<base64-ed25519-signature>"
}
```

### 3.2 Relay Verification & Privacy Guarantees
- `immutableSignature` covers: `envelopeId | messageId | envelopeType | senderId | recipientId | SHA-256(encryptedPayload) | nonce | createdAt | expiresAt | maxHops`.
- Mutable hop fields (`hopCount`, `sprayCopies`) are updated per hop while immutable fields remain cryptographically bound.
- **Relay nodes verify `immutableSignature` before storing or forwarding**. Any tampering drops the envelope immediately.
- **Relay nodes never possess decryption keys** for messages not addressed to their own `userId`.

### 3.3 Spray-and-Wait Forwarding Rules
1. **Direct Delivery Priority**: If a connected peer's verified `userId == envelope.recipientId`, deliver immediately (even if `sprayCopies == 1`), mark delivered, and expect a `DELIVERY_ACK` envelope.
2. **Binary Spray Phase (`sprayCopies > 1`)**: When meeting an eligible relay-enabled peer that has not already seen `envelopeId` and `hopCount < maxHops`:
   - Transfer `floor(sprayCopies / 2)` copies to the peer with `hopCount = envelope.hopCount + 1`.
   - Retain `ceil(sprayCopies / 2)` copies locally.
   - Record the peer ID in `forwardedToPeerIds` to prevent ping-pong forwarding.
3. **Wait Phase (`sprayCopies == 1`)**: Hold the single remaining copy until either the destination `recipientId` is encountered directly, Internet connectivity returns (allowing online upload), a matching `DELIVERY_ACK` arrives, or `expiresAt` is reached.
4. **Resource & Battery Guardrails**:
   - Relay Mode is **opt-in** (`relayModeEnabled` in `LocalUser`).
   - Pause background relaying when battery < `20%` (unless charging) or Android Power Save Mode is active.
   - Enforce a configurable relay storage cap (default `25 MB`), evicting oldest/lowest-priority envelopes first.

---

## 4. Communication Mode Resolution

```text
User sends message
  ├── Save locally to Room (Message + PendingMessage) immediately (offline-first)
  ├── If Online & Socket/REST reachable:
  │     └── Send encrypted payload via Socket.IO / REST (idempotent messageId)
  └── If Offline (or online delivery fails):
        ├── If recipient is a connected Nearby/Wi-Fi Direct peer:
        │     └── Deliver directly over OfflineTransport
        └── Else:
              └── Enqueue MeshEnvelope into RelayQueue (Spray-and-Wait)
                  and retry online sync automatically via WorkManager when Internet returns
```

---

## 5. Git Commit Convention

This repository follows **Conventional Commits** aligned with project phases:
- `chore(repo): ...` — repository, tooling, and infrastructure setup
- `feat(backend): ...` — NestJS API, Prisma schema, Socket.IO, FCM
- `feat(android): ...` — Android Clean Architecture, Room, Crypto, Transports, Mesh, Compose UI
- `test(backend|android): ...` — automated unit and integration tests
- `docs(...): ...` — architecture and usage documentation
