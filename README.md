# Offline Connect

**Offline Connect** is a hybrid online + offline-first Android messaging platform with optional centralized backend services and opportunistic multi-hop mesh networking.

## Core Capabilities

- **Hybrid Identity**: Every installation generates a permanent local cryptographic identity (`usr_<uuid>`, `dev_<uuid>`, Ed25519 + X25519 keys) completely offline. Users can optionally link that exact identity to an online account later without changing their User ID.
- **Online Messaging**: Real-time end-to-end encrypted (E2EE) messaging via REST + Socket.IO backed by NestJS, PostgreSQL (Prisma), Redis, and Firebase Cloud Messaging (FCM). The backend stores ciphertext only and can never read message contents.
- **Direct Offline Messaging**: Internet-independent discovery, mutual Ed25519 handshake, and direct encrypted messaging using Google Nearby Connections, Android Wi-Fi Direct, and Bluetooth BLE discovery.
- **Multi-Hop Mesh Routing**: Independent Store-and-Forward + binary Spray-and-Wait routing engine with Ed25519 envelope integrity verification, configurable hop limits, TTL expiration, deduplication, ACK propagation, storage quotas, and battery-aware relay policies.
- **End-to-End Encryption**: Android Keystore-protected private keys, X25519 key agreement, HKDF-SHA256 + symmetric chain ratcheting, AES-256-GCM authenticated encryption with AAD, replay protection, and QR code safety-number verification.

## Repository Layout

```text
.
├── android/               # Native Android app (Kotlin, Jetpack Compose, Hilt, Room, WorkManager)
├── backend/               # NestJS backend (TypeScript, Prisma, PostgreSQL, Redis, Socket.IO, FCM)
├── docs/                  # Architecture, E2EE, and Mesh protocol specifications
├── docker-compose.yml     # Local PostgreSQL 16 + Redis 7 stack
└── README.md
```

## Quick Start (Infrastructure)

Start PostgreSQL 16 and Redis 7 locally using Docker:

```bash
docker compose up -d
```

Verify containers are healthy:

```bash
docker compose ps
```

## Roadmap (Phase-by-Phase)

1. **Phase 1**: Workspace bootstrap, Docker Postgres/Redis stack, and protocol/architecture documentation.
2. **Phase 2**: NestJS backend core, Prisma PostgreSQL schema, hybrid identity linking, JWT auth, and key-bundle discovery.
3. **Phase 3**: Real-time Socket.IO gateway, idempotent E2EE messaging, offline queueing, delta sync, FCM, and tests.
4. **Phase 4**: Android Gradle/Compose/Hilt scaffold and 12-entity Room database.
5. **Phase 5**: Android Keystore wrapper, E2EE crypto engine, session ratcheting, and Hybrid Identity Manager.
6. **Phase 6**: Android online transport (Retrofit + Socket.IO), connectivity monitoring, and WorkManager sync.
7. **Phase 7**: Offline transport abstraction (Google Nearby Connections, Wi-Fi Direct, BLE) and mutual peer handshake.
8. **Phase 8**: Store-and-Forward + Spray-and-Wait Mesh Routing Engine and multi-hop simulation tests.
9. **Phase 9**: Material 3 Jetpack Compose UI/UX across all 6 primary screens + Onboarding & QR pairing.

See [docs/architecture.md](docs/architecture.md) for detailed protocol, cryptographic, and database specifications.
