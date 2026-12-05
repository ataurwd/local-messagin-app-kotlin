import { ConflictException, Injectable, NotFoundException } from '@nestjs/common';
import { PrismaService } from '../prisma/prisma.service';
import { RegisterDeviceDto } from './dto/register-device.dto';
import { UpdateProfileDto } from './dto/update-profile.dto';
import { OneTimePreKeyDto, UploadPreKeyBundleDto } from './dto/upload-prekey-bundle.dto';

const PUBLIC_USER_SELECT = {
  id: true,
  username: true,
  displayName: true,
  identityPublicKey: true,
  signingPublicKey: true,
  keyFingerprint: true,
  createdAt: true,
} as const;

@Injectable()
export class UsersService {
  constructor(private readonly prisma: PrismaService) {}

  async getMe(userId: string) {
    const user = await this.prisma.user.findUnique({
      where: { id: userId },
      select: {
        ...PUBLIC_USER_SELECT,
        email: true,
        updatedAt: true,
        devices: {
          select: {
            id: true,
            deviceName: true,
            platform: true,
            lastActiveAt: true,
            createdAt: true,
          },
          orderBy: { lastActiveAt: 'desc' },
        },
      },
    });

    if (!user) {
      throw new NotFoundException('User not found');
    }

    return user;
  }

  async updateProfile(userId: string, dto: UpdateProfileDto) {
    const normalizedUsername = dto.username
      ? dto.username.trim().replace(/^@/, '').toLowerCase()
      : undefined;

    if (normalizedUsername) {
      const existing = await this.prisma.user.findUnique({
        where: { username: normalizedUsername },
        select: { id: true },
      });
      if (existing && existing.id !== userId) {
        throw new ConflictException('Username is already taken');
      }
    }

    return this.prisma.user.update({
      where: { id: userId },
      data: {
        displayName: dto.displayName?.trim(),
        username: normalizedUsername,
      },
      select: {
        ...PUBLIC_USER_SELECT,
        email: true,
        updatedAt: true,
      },
    });
  }

  async searchUsers(rawQuery: string, requesterId: string) {
    const query = rawQuery.trim();
    if (!query) {
      return [];
    }

    const strippedUsername = query.replace(/^@/, '').toLowerCase();

    return this.prisma.user.findMany({
      where: {
        id: { not: requesterId },
        OR: [
          { id: { equals: query } },
          { username: { contains: strippedUsername, mode: 'insensitive' } },
          { displayName: { contains: query, mode: 'insensitive' } },
        ],
      },
      select: PUBLIC_USER_SELECT,
      take: 25,
      orderBy: { createdAt: 'desc' },
    });
  }

  async getPublicProfile(userId: string) {
    const user = await this.prisma.user.findUnique({
      where: { id: userId },
      select: PUBLIC_USER_SELECT,
    });

    if (!user) {
      throw new NotFoundException('User not found');
    }

    return user;
  }

  async listDevices(userId: string) {
    return this.prisma.device.findMany({
      where: { userId },
      select: {
        id: true,
        deviceName: true,
        platform: true,
        lastActiveAt: true,
        createdAt: true,
      },
      orderBy: { lastActiveAt: 'desc' },
    });
  }

  async registerOrUpdateDevice(userId: string, dto: RegisterDeviceDto) {
    return this.prisma.device.upsert({
      where: { id: dto.deviceId },
      update: {
        userId,
        deviceName: dto.deviceName.trim(),
        platform: dto.platform ?? 'ANDROID',
        fcmToken: dto.fcmToken ?? undefined,
        lastActiveAt: new Date(),
      },
      create: {
        id: dto.deviceId,
        userId,
        deviceName: dto.deviceName.trim(),
        platform: dto.platform ?? 'ANDROID',
        fcmToken: dto.fcmToken ?? null,
      },
      select: {
        id: true,
        deviceName: true,
        platform: true,
        lastActiveAt: true,
        createdAt: true,
      },
    });
  }

  async removeDevice(userId: string, deviceId: string) {
    const device = await this.prisma.device.findFirst({
      where: { id: deviceId, userId },
    });

    if (!device) {
      throw new NotFoundException('Device not found for this account');
    }

    await this.prisma.device.delete({ where: { id: deviceId } });
    return { removed: true, deviceId };
  }

  async uploadPreKeyBundle(userId: string, deviceId: string, dto: UploadPreKeyBundleDto) {
    const oneTimePreKeysJson = JSON.stringify(dto.oneTimePreKeys ?? []);

    const bundle = await this.prisma.preKeyBundle.upsert({
      where: {
        userId_deviceId: { userId, deviceId },
      },
      update: {
        signedPreKey: dto.signedPreKey,
        signedPreKeySignature: dto.signedPreKeySignature,
        oneTimePreKeysJson,
        keyVersion: dto.keyVersion ?? { increment: 1 },
      },
      create: {
        userId,
        deviceId,
        signedPreKey: dto.signedPreKey,
        signedPreKeySignature: dto.signedPreKeySignature,
        oneTimePreKeysJson,
        keyVersion: dto.keyVersion ?? 1,
      },
    });

    return {
      userId: bundle.userId,
      deviceId: bundle.deviceId,
      keyVersion: bundle.keyVersion,
      oneTimePreKeyCount: (dto.oneTimePreKeys ?? []).length,
      updatedAt: bundle.updatedAt,
    };
  }

  async getPreKeyBundles(targetUserId: string) {
    const user = await this.prisma.user.findUnique({
      where: { id: targetUserId },
      select: {
        ...PUBLIC_USER_SELECT,
        preKeyBundles: {
          orderBy: { updatedAt: 'desc' },
        },
      },
    });

    if (!user) {
      throw new NotFoundException('Target user not found');
    }

    const bundles = await Promise.all(
      user.preKeyBundles.map(async (bundle) => {
        let oneTimePreKey: OneTimePreKeyDto | null = null;
        try {
          const parsed = JSON.parse(bundle.oneTimePreKeysJson) as OneTimePreKeyDto[];
          if (Array.isArray(parsed) && parsed.length > 0) {
            oneTimePreKey = parsed[0];
            const remaining = parsed.slice(1);
            await this.prisma.preKeyBundle.update({
              where: { id: bundle.id },
              data: { oneTimePreKeysJson: JSON.stringify(remaining) },
            });
          }
        } catch {
          oneTimePreKey = null;
        }

        return {
          deviceId: bundle.deviceId,
          signedPreKey: bundle.signedPreKey,
          signedPreKeySignature: bundle.signedPreKeySignature,
          oneTimePreKey,
          keyVersion: bundle.keyVersion,
          updatedAt: bundle.updatedAt,
        };
      }),
    );

    return {
      userId: user.id,
      username: user.username,
      displayName: user.displayName,
      identityPublicKey: user.identityPublicKey,
      signingPublicKey: user.signingPublicKey,
      keyFingerprint: user.keyFingerprint,
      deviceBundles: bundles,
    };
  }
}
