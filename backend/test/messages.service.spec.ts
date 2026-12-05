import { ReceiptStatus } from '@prisma/client';
import { MessagesService } from '../src/messages/messages.service';
import { PrismaService } from '../src/prisma/prisma.service';

describe('MessagesService', () => {
  let service: MessagesService;
  let prisma: {
    encryptedMessage: { findUnique: jest.Mock; findMany: jest.Mock };
    user: { findUnique: jest.Mock };
    messageReceipt: { upsert: jest.Mock; findMany: jest.Mock };
    offlineQueueItem: { updateMany: jest.Mock; count: jest.Mock };
    $transaction: jest.Mock;
  };

  beforeEach(() => {
    prisma = {
      encryptedMessage: { findUnique: jest.fn(), findMany: jest.fn() },
      user: { findUnique: jest.fn() },
      messageReceipt: { upsert: jest.fn(), findMany: jest.fn() },
      offlineQueueItem: { updateMany: jest.fn(), count: jest.fn() },
      $transaction: jest.fn(),
    };

    service = new MessagesService(prisma as unknown as PrismaService);
  });

  it('processes duplicate messageId idempotently without creating duplicate rows', async () => {
    const existingMessage = {
      id: '550e8400-e29b-41d4-a716-446655440000',
      conversationId: 'conv_1',
      senderId: 'usr_alice',
      recipientId: 'usr_bob',
      encryptedPayload: 'ciphertext-b64',
      nonce: 'nonce-b64',
      ratchetHeader: 'header-b64',
      signature: 'sig-b64',
      receipts: [],
    };
    prisma.encryptedMessage.findUnique.mockResolvedValue(existingMessage);

    const result = await service.sendMessage('usr_alice', 'dev_alice1', {
      messageId: existingMessage.id,
      conversationId: 'conv_1',
      recipientId: 'usr_bob',
      encryptedPayload: 'ciphertext-b64',
      nonce: 'nonce-b64',
      ratchetHeader: 'header-b64',
      signature: 'sig-b64',
    });

    expect(result.duplicate).toBe(true);
    expect(result.message.id).toBe(existingMessage.id);
    expect(prisma.$transaction).not.toHaveBeenCalled();
  });

  it('stores encrypted message and enqueues offline delivery item for recipient', async () => {
    prisma.encryptedMessage.findUnique.mockResolvedValue(null);
    prisma.user.findUnique.mockResolvedValue({ id: 'usr_bob' });

    const offlineQueueUpsert = jest.fn().mockResolvedValue({});
    const encryptedCreate = jest.fn().mockResolvedValue({
      id: '550e8400-e29b-41d4-a716-446655440001',
      conversationId: 'conv_1',
      senderId: 'usr_alice',
      recipientId: 'usr_bob',
      encryptedPayload: 'ciphertext-b64',
      receipts: [],
    });

    prisma.$transaction.mockImplementation(async (cb) =>
      cb({
        conversation: { upsert: jest.fn() },
        conversationMember: { upsert: jest.fn() },
        encryptedMessage: { create: encryptedCreate },
        offlineQueueItem: { upsert: offlineQueueUpsert },
      }),
    );

    const result = await service.sendMessage('usr_alice', 'dev_alice1', {
      messageId: '550e8400-e29b-41d4-a716-446655440001',
      conversationId: 'conv_1',
      recipientId: 'usr_bob',
      encryptedPayload: 'ciphertext-b64',
      nonce: 'nonce-b64',
      ratchetHeader: 'header-b64',
      signature: 'sig-b64',
    });

    expect(result.duplicate).toBe(false);
    expect(encryptedCreate).toHaveBeenCalledTimes(1);
    expect(offlineQueueUpsert).toHaveBeenCalledWith(
      expect.objectContaining({
        create: expect.objectContaining({
          recipientUserId: 'usr_bob',
          messageId: '550e8400-e29b-41d4-a716-446655440001',
          delivered: false,
        }),
      }),
    );
  });

  it('marks offline queue item delivered when recipient sends DELIVERED receipt', async () => {
    prisma.encryptedMessage.findUnique.mockResolvedValue({
      id: '550e8400-e29b-41d4-a716-446655440001',
      senderId: 'usr_alice',
      recipientId: 'usr_bob',
      conversationId: 'conv_1',
    });
    prisma.messageReceipt.upsert.mockResolvedValue({
      id: 'rec-1',
      messageId: '550e8400-e29b-41d4-a716-446655440001',
      userId: 'usr_bob',
      status: ReceiptStatus.DELIVERED,
    });
    prisma.offlineQueueItem.updateMany.mockResolvedValue({ count: 1 });

    const res = await service.updateReceipt('usr_bob', 'dev_bob1', {
      messageId: '550e8400-e29b-41d4-a716-446655440001',
      status: ReceiptStatus.DELIVERED,
    });

    expect(res.senderId).toBe('usr_alice');
    expect(prisma.offlineQueueItem.updateMany).toHaveBeenCalledWith(
      expect.objectContaining({
        where: expect.objectContaining({
          recipientUserId: 'usr_bob',
          messageId: '550e8400-e29b-41d4-a716-446655440001',
          delivered: false,
        }),
      }),
    );
  });

  it('returns delta sync messages, receipts, and nextCursor', async () => {
    const t1 = new Date('2026-12-05T10:00:00.000Z');
    prisma.encryptedMessage.findMany.mockResolvedValue([
      { id: 'msg-1', serverReceivedAt: t1, receipts: [] },
    ]);
    prisma.messageReceipt.findMany.mockResolvedValue([]);
    prisma.offlineQueueItem.count.mockResolvedValue(0);

    const delta = await service.syncDelta('usr_alice', '2026-12-05T09:00:00.000Z', 50);

    expect(delta.messages).toHaveLength(1);
    expect(delta.nextCursor).toBe(t1.toISOString());
    expect(delta.hasMore).toBe(false);
  });
});
