import { ConflictException, UnauthorizedException } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { JwtService } from '@nestjs/jwt';
import * as bcrypt from 'bcryptjs';
import { AuthService } from '../src/auth/auth.service';
import { PrismaService } from '../src/prisma/prisma.service';

describe('AuthService', () => {
  let service: AuthService;
  let prisma: {
    user: { findFirst: jest.Mock; create: jest.Mock };
    device: { create: jest.Mock; upsert: jest.Mock; update: jest.Mock };
    refreshToken: {
      create: jest.Mock;
      findUnique: jest.Mock;
      update: jest.Mock;
      updateMany: jest.Mock;
    };
    $transaction: jest.Mock;
  };
  let jwtService: { signAsync: jest.Mock };
  let configService: { get: jest.Mock; getOrThrow: jest.Mock };

  beforeEach(() => {
    prisma = {
      user: { findFirst: jest.fn(), create: jest.fn() },
      device: { create: jest.fn(), upsert: jest.fn(), update: jest.fn() },
      refreshToken: {
        create: jest.fn(),
        findUnique: jest.fn(),
        update: jest.fn(),
        updateMany: jest.fn(),
      },
      $transaction: jest.fn(),
    };

    jwtService = {
      signAsync: jest.fn().mockResolvedValue('signed-access-jwt'),
    };

    configService = {
      get: jest.fn((key: string, defaultVal?: unknown) => {
        if (key === 'JWT_ACCESS_TTL') return '15m';
        if (key === 'JWT_REFRESH_TTL_DAYS') return 30;
        return defaultVal;
      }),
      getOrThrow: jest.fn().mockReturnValue('super-secret-jwt-key-for-tests-12345'),
    };

    service = new AuthService(
      prisma as unknown as PrismaService,
      jwtService as unknown as JwtService,
      configService as unknown as ConfigService,
    );
  });

  it('registers a hybrid identity preserving the permanent client-generated userId', async () => {
    prisma.user.findFirst.mockResolvedValue(null);
    prisma.$transaction.mockImplementation(async (cb) =>
      cb({
        user: {
          create: jest.fn().mockResolvedValue({
            id: 'usr_8f29a12c',
            username: 'ataur',
            email: 'ataur@example.com',
            displayName: 'Ataur',
            identityPublicKey: 'x25519-pub',
            signingPublicKey: 'ed25519-pub',
            keyFingerprint: 'fp-1234',
          }),
        },
        device: {
          create: jest.fn().mockResolvedValue({
            id: 'dev_91ac32',
            deviceName: 'Pixel 9',
          }),
        },
      }),
    );
    prisma.refreshToken.create.mockResolvedValue({ id: 'rt-1' });

    const res = await service.register({
      userId: 'usr_8f29a12c',
      deviceId: 'dev_91ac32',
      deviceName: 'Pixel 9',
      displayName: 'Ataur',
      username: '@Ataur',
      email: 'Ataur@Example.com',
      password: 'StrongPassword123!',
      identityPublicKey: 'x25519-pub',
      signingPublicKey: 'ed25519-pub',
      keyFingerprint: 'fp-1234',
    });

    expect(res.user.id).toBe('usr_8f29a12c');
    expect(res.user.username).toBe('ataur');
    expect(res.accessToken).toBe('signed-access-jwt');
    expect(res.refreshToken).toBeTruthy();
    expect(prisma.refreshToken.create).toHaveBeenCalledTimes(1);
  });

  it('rejects registration when permanent userId is already linked', async () => {
    prisma.user.findFirst.mockResolvedValue({ id: 'usr_8f29a12c', username: 'existing' });

    await expect(
      service.register({
        userId: 'usr_8f29a12c',
        deviceId: 'dev_91ac32',
        deviceName: 'Pixel 9',
        displayName: 'Ataur',
        username: 'ataur',
        password: 'StrongPassword123!',
        identityPublicKey: 'x25519-pub',
        signingPublicKey: 'ed25519-pub',
        keyFingerprint: 'fp-1234',
      }),
    ).rejects.toThrow(ConflictException);
  });

  it('authenticates via username with leading @ and upserts device', async () => {
    const hash = await bcrypt.hash('Password123!', 4);
    prisma.user.findFirst.mockResolvedValue({
      id: 'usr_8f29a12c',
      username: 'ataur',
      email: 'ataur@example.com',
      passwordHash: hash,
      displayName: 'Ataur',
      identityPublicKey: 'x25519-pub',
      signingPublicKey: 'ed25519-pub',
      keyFingerprint: 'fp-1234',
    });
    prisma.device.upsert.mockResolvedValue({ id: 'dev_second', deviceName: 'Galaxy S24' });
    prisma.refreshToken.create.mockResolvedValue({ id: 'rt-2' });

    const res = await service.login({
      identifier: '@ataur',
      password: 'Password123!',
      deviceId: 'dev_second',
      deviceName: 'Galaxy S24',
    });

    expect(res.user.id).toBe('usr_8f29a12c');
    expect(res.device.id).toBe('dev_second');
  });

  it('rotates refresh tokens and rejects revoked tokens', async () => {
    prisma.refreshToken.findUnique.mockResolvedValue({
      id: 'rt-old',
      deviceId: 'dev_91ac32',
      revokedAt: null,
      expiresAt: new Date(Date.now() + 60_000),
      user: {
        id: 'usr_8f29a12c',
        username: 'ataur',
        email: null,
        displayName: 'Ataur',
        identityPublicKey: 'x25519-pub',
        signingPublicKey: 'ed25519-pub',
        keyFingerprint: 'fp-1234',
      },
      device: { id: 'dev_91ac32', deviceName: 'Pixel 9' },
    });
    prisma.refreshToken.update.mockResolvedValue({});
    prisma.device.update.mockResolvedValue({});
    prisma.refreshToken.create.mockResolvedValue({ id: 'rt-new' });

    const refreshed = await service.refresh({
      refreshToken: 'raw-refresh-token',
      deviceId: 'dev_91ac32',
    });

    expect(prisma.refreshToken.update).toHaveBeenCalledWith(
      expect.objectContaining({ where: { id: 'rt-old' } }),
    );
    expect(refreshed.accessToken).toBe('signed-access-jwt');

    prisma.refreshToken.findUnique.mockResolvedValue({
      id: 'rt-old',
      deviceId: 'dev_91ac32',
      revokedAt: new Date(),
      expiresAt: new Date(Date.now() + 60_000),
    });

    await expect(
      service.refresh({ refreshToken: 'raw-refresh-token', deviceId: 'dev_91ac32' }),
    ).rejects.toThrow(UnauthorizedException);
  });
});
