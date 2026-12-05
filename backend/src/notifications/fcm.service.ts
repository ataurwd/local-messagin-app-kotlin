import { Injectable, Logger, OnModuleInit } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import * as fs from 'fs';
import { PrismaService } from '../prisma/prisma.service';

interface FirebaseMessagingLike {
  sendEachForMulticast(message: {
    tokens: string[];
    data: Record<string, string>;
    android?: { priority?: 'high' | 'normal' };
  }): Promise<{ successCount: number; failureCount: number }>;
}

@Injectable()
export class FcmService implements OnModuleInit {
  private readonly logger = new Logger(FcmService.name);
  private messagingClient: FirebaseMessagingLike | null = null;

  constructor(
    private readonly configService: ConfigService,
    private readonly prisma: PrismaService,
  ) {}

  onModuleInit(): void {
    const serviceAccountPath = this.configService.get<string>('FIREBASE_SERVICE_ACCOUNT_PATH');
    if (!serviceAccountPath) {
      this.logger.log(
        'FCM running in local fallback mode (FIREBASE_SERVICE_ACCOUNT_PATH not configured)',
      );
      return;
    }

    if (!fs.existsSync(serviceAccountPath)) {
      this.logger.warn(
        `FIREBASE_SERVICE_ACCOUNT_PATH does not exist (${serviceAccountPath}); FCM disabled`,
      );
      return;
    }

    try {
      // Optional peer dependency: loaded dynamically only when credentials are provided
      // eslint-disable-next-line @typescript-eslint/no-require-imports
      const admin = require('firebase-admin');
      const serviceAccount = JSON.parse(fs.readFileSync(serviceAccountPath, 'utf8'));
      if (!admin.apps?.length) {
        admin.initializeApp({
          credential: admin.credential.cert(serviceAccount),
        });
      }
      this.messagingClient = admin.messaging();
      this.logger.log('Firebase Cloud Messaging initialized');
    } catch (error) {
      this.logger.warn(
        `Could not initialize firebase-admin (${(error as Error).message}); using fallback mode`,
      );
    }
  }

  /**
   * Sends a data-only wake-up push notification for an encrypted message.
   * Never includes plaintext content.
   */
  async notifyNewEncryptedMessage(params: {
    recipientUserId: string;
    messageId: string;
    conversationId: string;
    senderId: string;
  }): Promise<{ sent: number; mode: 'fcm' | 'fallback' }> {
    const devices = await this.prisma.device.findMany({
      where: {
        userId: params.recipientUserId,
        fcmToken: { not: null },
      },
      select: { fcmToken: true },
    });

    const tokens = devices
      .map((d) => d.fcmToken)
      .filter((t): t is string => Boolean(t && t.trim().length > 0));

    if (tokens.length === 0) {
      return { sent: 0, mode: this.messagingClient ? 'fcm' : 'fallback' };
    }

    if (!this.messagingClient) {
      this.logger.debug(
        `[FCM Fallback] Would notify ${tokens.length} device(s) of user=${params.recipientUserId} for message=${params.messageId}`,
      );
      return { sent: tokens.length, mode: 'fallback' };
    }

    try {
      const result = await this.messagingClient.sendEachForMulticast({
        tokens,
        data: {
          type: 'ENCRYPTED_MESSAGE',
          messageId: params.messageId,
          conversationId: params.conversationId,
          senderId: params.senderId,
        },
        android: { priority: 'high' },
      });
      return { sent: result.successCount, mode: 'fcm' };
    } catch (error) {
      this.logger.warn(`FCM push delivery failed: ${(error as Error).message}`);
      return { sent: 0, mode: 'fcm' };
    }
  }
}
