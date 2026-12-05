import {
  BadRequestException,
  ConflictException,
  Injectable,
  Logger,
  NotImplementedException,
  UnauthorizedException,
} from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { JwtService, JwtSignOptions } from '@nestjs/jwt';
import * as bcrypt from 'bcryptjs';
import { createHash, randomBytes } from 'crypto';
import { PrismaService } from '../prisma/prisma.service';
import { GoogleAuthDto } from './dto/google-auth.dto';
import { LoginDto } from './dto/login.dto';
import { RefreshTokenDto } from './dto/refresh-token.dto';
import { RegisterDto } from './dto/register.dto';
import { JwtPayload } from './interfaces/jwt-payload.interface';

export interface AuthTokenResponse {
  accessToken: string;
  refreshToken: string;
  expiresIn: string;
  user: {
    id: string;
    username: string | null;
    email: string | null;
    displayName: string;
    identityPublicKey: string;
    signingPublicKey: string;
    keyFingerprint: string;
  };
  device: {
    id: string;
    deviceName: string;
  };
}

@Injectable()
export class AuthService {
  private readonly logger = new Logger(AuthService.name);
  private readonly BCRYPT_ROUNDS = 12;

  constructor(
    private readonly prisma: PrismaService,
    private readonly jwtService: JwtService,
    private readonly configService: ConfigService,
  ) {}

  async register(dto: RegisterDto): Promise<AuthTokenResponse> {
    if (!dto.email && !dto.username) {
      throw new BadRequestException('Either email or username must be provided to register');
    }

    const normalizedUsername = dto.username ? this.normalizeUsername(dto.username) : null;
    const normalizedEmail = dto.email ? dto.email.trim().toLowerCase() : null;

    const existingUser = await this.prisma.user.findFirst({
      where: {
        OR: [
          { id: dto.userId },
          ...(normalizedUsername ? [{ username: normalizedUsername }] : []),
          ...(normalizedEmail ? [{ email: normalizedEmail }] : []),
        ],
      },
    });

    if (existingUser) {
      if (existingUser.id === dto.userId) {
        throw new ConflictException('This local identity is already linked to an online account');
      }
      if (normalizedUsername && existingUser.username === normalizedUsername) {
        throw new ConflictException('Username is already taken');
      }
      throw new ConflictException('Email is already registered');
    }

    const passwordHash = await bcrypt.hash(dto.password, this.BCRYPT_ROUNDS);

    const { user, device } = await this.prisma.$transaction(async (tx) => {
      const createdUser = await tx.user.create({
        data: {
          id: dto.userId,
          username: normalizedUsername,
          email: normalizedEmail,
          passwordHash,
          displayName: dto.displayName.trim(),
          identityPublicKey: dto.identityPublicKey,
          signingPublicKey: dto.signingPublicKey,
          keyFingerprint: dto.keyFingerprint,
        },
      });

      const createdDevice = await tx.device.create({
        data: {
          id: dto.deviceId,
          userId: createdUser.id,
          deviceName: dto.deviceName.trim(),
          fcmToken: dto.fcmToken ?? null,
        },
      });

      return { user: createdUser, device: createdDevice };
    });

    return this.issueTokens(user, device);
  }

  async login(dto: LoginDto): Promise<AuthTokenResponse> {
    const rawIdentifier = dto.identifier.trim();
    const isEmail = rawIdentifier.includes('@') && !rawIdentifier.startsWith('@');
    const normalizedIdentifier = isEmail
      ? rawIdentifier.toLowerCase()
      : this.normalizeUsername(rawIdentifier);

    const user = await this.prisma.user.findFirst({
      where: isEmail
        ? { email: normalizedIdentifier }
        : { username: normalizedIdentifier },
    });

    if (!user || !user.passwordHash) {
      throw new UnauthorizedException('Invalid credentials');
    }

    const validPassword = await bcrypt.compare(dto.password, user.passwordHash);
    if (!validPassword) {
      throw new UnauthorizedException('Invalid credentials');
    }

    const device = await this.prisma.device.upsert({
      where: { id: dto.deviceId },
      update: {
        userId: user.id,
        deviceName: dto.deviceName.trim(),
        fcmToken: dto.fcmToken ?? undefined,
        lastActiveAt: new Date(),
      },
      create: {
        id: dto.deviceId,
        userId: user.id,
        deviceName: dto.deviceName.trim(),
        fcmToken: dto.fcmToken ?? null,
      },
    });

    return this.issueTokens(user, device);
  }

  async googleAuth(dto: GoogleAuthDto): Promise<AuthTokenResponse> {
    const googleClientId = this.configService.get<string>('GOOGLE_CLIENT_ID');
    if (!googleClientId) {
      throw new NotImplementedException(
        'Google Sign-In is not configured on this server (missing GOOGLE_CLIENT_ID)',
      );
    }

    const tokenInfoUrl = `https://oauth2.googleapis.com/tokeninfo?id_token=${encodeURIComponent(dto.idToken)}`;
    const response = await fetch(tokenInfoUrl);
    if (!response.ok) {
      throw new UnauthorizedException('Invalid Google ID token');
    }

    const payload = (await response.json()) as {
      aud?: string;
      sub?: string;
      email?: string;
      name?: string;
    };

    if (payload.aud !== googleClientId || !payload.sub) {
      throw new UnauthorizedException('Google token audience mismatch');
    }

    let user = await this.prisma.user.findUnique({
      where: { googleSub: payload.sub },
    });

    if (!user && payload.email) {
      user = await this.prisma.user.findUnique({
        where: { email: payload.email.toLowerCase() },
      });
    }

    if (!user) {
      user = await this.prisma.user.create({
        data: {
          id: dto.userId,
          email: payload.email?.toLowerCase() ?? null,
          googleSub: payload.sub,
          displayName: dto.displayName.trim() || payload.name || 'Offline Connect User',
          identityPublicKey: dto.identityPublicKey,
          signingPublicKey: dto.signingPublicKey,
          keyFingerprint: dto.keyFingerprint,
        },
      });
    } else if (!user.googleSub) {
      user = await this.prisma.user.update({
        where: { id: user.id },
        data: { googleSub: payload.sub },
      });
    }

    const device = await this.prisma.device.upsert({
      where: { id: dto.deviceId },
      update: {
        userId: user.id,
        deviceName: dto.deviceName.trim(),
        fcmToken: dto.fcmToken ?? undefined,
        lastActiveAt: new Date(),
      },
      create: {
        id: dto.deviceId,
        userId: user.id,
        deviceName: dto.deviceName.trim(),
        fcmToken: dto.fcmToken ?? null,
      },
    });

    return this.issueTokens(user, device);
  }

  async refresh(dto: RefreshTokenDto): Promise<AuthTokenResponse> {
    const tokenHash = this.hashToken(dto.refreshToken);
    const stored = await this.prisma.refreshToken.findUnique({
      where: { tokenHash },
      include: { user: true, device: true },
    });

    if (!stored || stored.revokedAt || stored.deviceId !== dto.deviceId) {
      throw new UnauthorizedException('Invalid or revoked refresh token');
    }

    if (stored.expiresAt.getTime() <= Date.now()) {
      throw new UnauthorizedException('Refresh token expired');
    }

    // Rotate refresh token: revoke the consumed token and issue a fresh pair
    await this.prisma.refreshToken.update({
      where: { id: stored.id },
      data: { revokedAt: new Date() },
    });

    await this.prisma.device.update({
      where: { id: stored.device.id },
      data: { lastActiveAt: new Date() },
    });

    return this.issueTokens(stored.user, stored.device);
  }

  async logout(userId: string, deviceId: string): Promise<{ loggedOut: true }> {
    await this.prisma.refreshToken.updateMany({
      where: {
        userId,
        deviceId,
        revokedAt: null,
      },
      data: { revokedAt: new Date() },
    });
    this.logger.log(`Revoked refresh tokens for user=${userId} device=${deviceId}`);
    return { loggedOut: true };
  }

  private async issueTokens(
    user: {
      id: string;
      username: string | null;
      email: string | null;
      displayName: string;
      identityPublicKey: string;
      signingPublicKey: string;
      keyFingerprint: string;
    },
    device: { id: string; deviceName: string },
  ): Promise<AuthTokenResponse> {
    const accessTtl = this.configService.get<string>('JWT_ACCESS_TTL', '15m');
    const refreshTtlDays = this.configService.get<number>('JWT_REFRESH_TTL_DAYS', 30);

    const payload: JwtPayload = {
      sub: user.id,
      deviceId: device.id,
      username: user.username,
    };

    const accessToken = await this.jwtService.signAsync(payload, {
      secret: this.configService.getOrThrow<string>('JWT_ACCESS_SECRET'),
      expiresIn: accessTtl as JwtSignOptions['expiresIn'],
    });

    const rawRefreshToken = randomBytes(48).toString('base64url');
    const tokenHash = this.hashToken(rawRefreshToken);
    const expiresAt = new Date(Date.now() + refreshTtlDays * 24 * 60 * 60 * 1000);

    await this.prisma.refreshToken.create({
      data: {
        userId: user.id,
        deviceId: device.id,
        tokenHash,
        expiresAt,
      },
    });

    return {
      accessToken,
      refreshToken: rawRefreshToken,
      expiresIn: accessTtl,
      user: {
        id: user.id,
        username: user.username,
        email: user.email,
        displayName: user.displayName,
        identityPublicKey: user.identityPublicKey,
        signingPublicKey: user.signingPublicKey,
        keyFingerprint: user.keyFingerprint,
      },
      device: {
        id: device.id,
        deviceName: device.deviceName,
      },
    };
  }

  private normalizeUsername(username: string): string {
    return username.trim().replace(/^@/, '').toLowerCase();
  }

  private hashToken(token: string): string {
    return createHash('sha256').update(token).digest('hex');
  }
}
