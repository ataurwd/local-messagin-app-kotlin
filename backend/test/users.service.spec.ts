import { PrismaService } from '../src/prisma/prisma.service';
import { UsersService } from '../src/users/users.service';

describe('UsersService', () => {
  let service: UsersService;
  let prisma: {
    user: { findMany: jest.Mock; findUnique: jest.Mock };
    preKeyBundle: { upsert: jest.Mock; update: jest.Mock };
  };

  beforeEach(() => {
    prisma = {
      user: { findMany: jest.fn(), findUnique: jest.fn() },
      preKeyBundle: { upsert: jest.fn(), update: jest.fn() },
    };

    service = new UsersService(prisma as unknown as PrismaService);
  });

  it('searches users by @username or userId excluding requester', async () => {
    prisma.user.findMany.mockResolvedValue([
      {
        id: 'usr_target123',
        username: 'alice',
        displayName: 'Alice',
        identityPublicKey: 'x25519-alice',
        signingPublicKey: 'ed25519-alice',
        keyFingerprint: 'fp-alice',
      },
    ]);

    const results = await service.searchUsers('@alice', 'usr_me123');
    expect(results).toHaveLength(1);
    expect(results[0].username).toBe('alice');
    expect(prisma.user.findMany).toHaveBeenCalledWith(
      expect.objectContaining({
        where: expect.objectContaining({
          id: { not: 'usr_me123' },
        }),
      }),
    );
  });

  it('pops one one-time pre-key when fetching a target user PreKeyBundle', async () => {
    prisma.user.findUnique.mockResolvedValue({
      id: 'usr_bob123',
      username: 'bob',
      displayName: 'Bob',
      identityPublicKey: 'x25519-bob',
      signingPublicKey: 'ed25519-bob',
      keyFingerprint: 'fp-bob',
      preKeyBundles: [
        {
          id: 'bundle-1',
          deviceId: 'dev_bob1',
          signedPreKey: 'spk-1',
          signedPreKeySignature: 'sig-1',
          oneTimePreKeysJson: JSON.stringify([
            { keyId: 'otk-1', publicKey: 'pub-1' },
            { keyId: 'otk-2', publicKey: 'pub-2' },
          ]),
          keyVersion: 2,
          updatedAt: new Date(),
        },
      ],
    });
    prisma.preKeyBundle.update.mockResolvedValue({});

    const res = await service.getPreKeyBundles('usr_bob123');

    expect(res.deviceBundles).toHaveLength(1);
    expect(res.deviceBundles[0].oneTimePreKey).toEqual({ keyId: 'otk-1', publicKey: 'pub-1' });
    expect(prisma.preKeyBundle.update).toHaveBeenCalledWith({
      where: { id: 'bundle-1' },
      data: {
        oneTimePreKeysJson: JSON.stringify([{ keyId: 'otk-2', publicKey: 'pub-2' }]),
      },
    });
  });
});
