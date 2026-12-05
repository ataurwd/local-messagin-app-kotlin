import {
  BadRequestException,
  ForbiddenException,
  Injectable,
  NotFoundException,
} from '@nestjs/common';
import { ConversationType, ReceiptStatus } from '@prisma/client';
import { PrismaService } from '../prisma/prisma.service';
import { UpdateReceiptDto } from './dto/receipt-update.dto';
import { SendMessageDto } from './dto/send-message.dto';

@Injectable()
export class MessagesService {
  constructor(private readonly prisma: PrismaService) {}

  /**
   * Idempotently stores an end-to-end encrypted message and enqueues it for
   * recipient offline delivery tracking. Never inspects or stores plaintext.
   */
  async sendMessage(senderId: string, senderDeviceId: string, dto: SendMessageDto) {
    if (senderId === dto.recipientId) {
      throw new BadRequestException('Cannot send a direct message to yourself');
    }

    const existing = await this.prisma.encryptedMessage.findUnique({
      where: { id: dto.messageId },
      include: { receipts: true },
    });

    if (existing) {
      if (existing.senderId !== senderId) {
        throw new ForbiddenException('Message ID already claimed by another sender');
      }
      return { message: existing, duplicate: true };
    }

    const recipient = await this.prisma.user.findUnique({
      where: { id: dto.recipientId },
      select: { id: true },
    });

    if (!recipient) {
      throw new NotFoundException(`Recipient ${dto.recipientId} not found`);
    }

    const clientCreatedAt = dto.clientCreatedAt ? new Date(dto.clientCreatedAt) : new Date();

    const message = await this.prisma.$transaction(async (tx) => {
      await tx.conversation.upsert({
        where: { id: dto.conversationId },
        update: { updatedAt: new Date() },
        create: {
          id: dto.conversationId,
          type: ConversationType.DIRECT,
        },
      });

      await tx.conversationMember.upsert({
        where: {
          conversationId_userId: {
            conversationId: dto.conversationId,
            userId: senderId,
          },
        },
        update: {},
        create: {
          conversationId: dto.conversationId,
          userId: senderId,
          role: 'MEMBER',
        },
      });

      await tx.conversationMember.upsert({
        where: {
          conversationId_userId: {
            conversationId: dto.conversationId,
            userId: dto.recipientId,
          },
        },
        update: {},
        create: {
          conversationId: dto.conversationId,
          userId: dto.recipientId,
          role: 'MEMBER',
        },
      });

      const created = await tx.encryptedMessage.create({
        data: {
          id: dto.messageId,
          conversationId: dto.conversationId,
          senderId,
          recipientId: dto.recipientId,
          senderDeviceId,
          encryptedPayload: dto.encryptedPayload,
          nonce: dto.nonce,
          ratchetHeader: dto.ratchetHeader,
          signature: dto.signature,
          clientCreatedAt,
        },
        include: { receipts: true },
      });

      await tx.offlineQueueItem.upsert({
        where: {
          recipientUserId_messageId: {
            recipientUserId: dto.recipientId,
            messageId: created.id,
          },
        },
        update: {},
        create: {
          recipientUserId: dto.recipientId,
          messageId: created.id,
          delivered: false,
        },
      });

      return created;
    });

    return { message, duplicate: false };
  }

  async getConversations(userId: string) {
    return this.prisma.conversation.findMany({
      where: {
        members: {
          some: { userId },
        },
      },
      include: {
        members: {
          include: {
            user: {
              select: {
                id: true,
                username: true,
                displayName: true,
                identityPublicKey: true,
                signingPublicKey: true,
                keyFingerprint: true,
              },
            },
          },
        },
        messages: {
          orderBy: { serverReceivedAt: 'desc' },
          take: 1,
        },
      },
      orderBy: { updatedAt: 'desc' },
    });
  }

  async getConversationMessages(
    userId: string,
    conversationId: string,
    limit: number = 50,
    before?: string,
  ) {
    const membership = await this.prisma.conversationMember.findUnique({
      where: {
        conversationId_userId: { conversationId, userId },
      },
    });

    if (!membership) {
      throw new ForbiddenException('You are not a member of this conversation');
    }

    const safeLimit = Math.min(Math.max(limit, 1), 200);

    return this.prisma.encryptedMessage.findMany({
      where: {
        conversationId,
        ...(before ? { serverReceivedAt: { lt: new Date(before) } } : {}),
      },
      include: { receipts: true },
      orderBy: { serverReceivedAt: 'desc' },
      take: safeLimit,
    });
  }

  async updateReceipt(userId: string, deviceId: string, dto: UpdateReceiptDto) {
    const message = await this.prisma.encryptedMessage.findUnique({
      where: { id: dto.messageId },
      select: { id: true, senderId: true, recipientId: true, conversationId: true },
    });

    if (!message) {
      throw new NotFoundException('Message not found');
    }

    if (message.recipientId !== userId && message.senderId !== userId) {
      throw new ForbiddenException('Not authorized to update receipt for this message');
    }

    const receipt = await this.prisma.messageReceipt.upsert({
      where: {
        messageId_userId_status: {
          messageId: dto.messageId,
          userId,
          status: dto.status,
        },
      },
      update: {
        deviceId,
        timestamp: new Date(),
      },
      create: {
        messageId: dto.messageId,
        userId,
        deviceId,
        status: dto.status,
      },
    });

    if (
      message.recipientId === userId &&
      (dto.status === ReceiptStatus.DELIVERED || dto.status === ReceiptStatus.READ)
    ) {
      await this.prisma.offlineQueueItem.updateMany({
        where: {
          recipientUserId: userId,
          messageId: dto.messageId,
          delivered: false,
        },
        data: {
          delivered: true,
          deliveredAt: new Date(),
          recipientDeviceId: deviceId,
        },
      });
    }

    return {
      receipt,
      senderId: message.senderId,
      conversationId: message.conversationId,
    };
  }

  async getPendingOfflineQueue(userId: string) {
    return this.prisma.offlineQueueItem.findMany({
      where: {
        recipientUserId: userId,
        delivered: false,
      },
      include: {
        message: {
          include: { receipts: true },
        },
      },
      orderBy: { createdAt: 'asc' },
      take: 200,
    });
  }

  async ackOfflineQueueItems(userId: string, deviceId: string, messageIds: string[]) {
    if (messageIds.length === 0) {
      return { acknowledged: 0 };
    }

    const result = await this.prisma.offlineQueueItem.updateMany({
      where: {
        recipientUserId: userId,
        messageId: { in: messageIds },
        delivered: false,
      },
      data: {
        delivered: true,
        deliveredAt: new Date(),
        recipientDeviceId: deviceId,
      },
    });

    return { acknowledged: result.count };
  }

  /**
   * Synchronizes encrypted messages and receipts across all registered devices
   * belonging to a user since the provided timestamp cursor.
   */
  async syncDelta(userId: string, sinceIso?: string, limit: number = 100) {
    const sinceDate = sinceIso ? new Date(sinceIso) : new Date(0);
    const safeLimit = Math.min(Math.max(limit, 1), 200);

    const [messages, receipts, pendingQueueCount] = await Promise.all([
      this.prisma.encryptedMessage.findMany({
        where: {
          OR: [{ senderId: userId }, { recipientId: userId }],
          serverReceivedAt: { gt: sinceDate },
        },
        include: { receipts: true },
        orderBy: { serverReceivedAt: 'asc' },
        take: safeLimit,
      }),
      this.prisma.messageReceipt.findMany({
        where: {
          message: {
            OR: [{ senderId: userId }, { recipientId: userId }],
          },
          timestamp: { gt: sinceDate },
        },
        orderBy: { timestamp: 'asc' },
        take: safeLimit,
      }),
      this.prisma.offlineQueueItem.count({
        where: {
          recipientUserId: userId,
          delivered: false,
        },
      }),
    ]);

    const nextCursor =
      messages.length > 0
        ? messages[messages.length - 1].serverReceivedAt.toISOString()
        : sinceIso ?? new Date().toISOString();

    return {
      messages,
      receipts,
      pendingQueueCount,
      nextCursor,
      hasMore: messages.length === safeLimit,
    };
  }
}
