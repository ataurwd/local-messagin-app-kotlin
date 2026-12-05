import { Logger, UsePipes, ValidationPipe } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import { JwtService } from '@nestjs/jwt';
import {
  ConnectedSocket,
  MessageBody,
  OnGatewayConnection,
  OnGatewayDisconnect,
  SubscribeMessage,
  WebSocketGateway,
  WebSocketServer,
} from '@nestjs/websockets';
import { Server, Socket } from 'socket.io';
import { JwtPayload } from '../auth/interfaces/jwt-payload.interface';
import { UpdateReceiptDto } from '../messages/dto/receipt-update.dto';
import { SendMessageDto } from '../messages/dto/send-message.dto';
import { SyncQueryDto } from '../messages/dto/sync-query.dto';
import { MessagesService } from '../messages/messages.service';
import { FcmService } from '../notifications/fcm.service';
import { RedisService } from '../redis/redis.service';

interface SocketAuthData {
  userId: string;
  deviceId: string;
}

@WebSocketGateway({
  namespace: '/messaging',
  cors: { origin: '*' },
})
@UsePipes(new ValidationPipe({ whitelist: true, transform: true }))
export class MessagingGateway implements OnGatewayConnection, OnGatewayDisconnect {
  @WebSocketServer()
  server: Server;

  private readonly logger = new Logger(MessagingGateway.name);

  constructor(
    private readonly jwtService: JwtService,
    private readonly configService: ConfigService,
    private readonly messagesService: MessagesService,
    private readonly redisService: RedisService,
    private readonly fcmService: FcmService,
  ) {}

  async handleConnection(client: Socket): Promise<void> {
    try {
      const token = this.extractToken(client);
      if (!token) {
        client.disconnect(true);
        return;
      }

      const payload = await this.jwtService.verifyAsync<JwtPayload>(token, {
        secret: this.configService.getOrThrow<string>('JWT_ACCESS_SECRET'),
      });

      const authData: SocketAuthData = {
        userId: payload.sub,
        deviceId: payload.deviceId,
      };
      client.data.auth = authData;

      await client.join(this.userRoom(authData.userId));
      await client.join(this.deviceRoom(authData.deviceId));
      await this.redisService.setUserOnline(authData.userId, authData.deviceId, client.id);

      this.logger.log(
        `Socket connected: user=${authData.userId} device=${authData.deviceId} socket=${client.id}`,
      );

      // Flush any offline-queued encrypted messages to the newly connected client
      const pending = await this.messagesService.getPendingOfflineQueue(authData.userId);
      if (pending.length > 0) {
        for (const item of pending) {
          client.emit('message:deliver', item.message);
        }
      }
    } catch (error) {
      this.logger.warn(`Socket auth rejected (${client.id}): ${(error as Error).message}`);
      client.disconnect(true);
    }
  }

  async handleDisconnect(client: Socket): Promise<void> {
    const auth = client.data.auth as SocketAuthData | undefined;
    if (!auth) return;

    await this.redisService.setUserOffline(auth.userId, auth.deviceId);
    this.logger.log(`Socket disconnected: user=${auth.userId} device=${auth.deviceId}`);
  }

  @SubscribeMessage('message:send')
  async handleSendMessage(
    @ConnectedSocket() client: Socket,
    @MessageBody() dto: SendMessageDto,
  ) {
    const auth = client.data.auth as SocketAuthData | undefined;
    if (!auth) {
      return { ok: false, error: 'Unauthorized' };
    }

    const { message, duplicate } = await this.messagesService.sendMessage(
      auth.userId,
      auth.deviceId,
      dto,
    );

    if (!duplicate) {
      await this.dispatchEncryptedMessage(message);
    }

    return {
      ok: true,
      duplicate,
      messageId: message.id,
      serverReceivedAt: message.serverReceivedAt,
    };
  }

  @SubscribeMessage('receipt:update')
  async handleReceiptUpdate(
    @ConnectedSocket() client: Socket,
    @MessageBody() dto: UpdateReceiptDto,
  ) {
    const auth = client.data.auth as SocketAuthData | undefined;
    if (!auth) {
      return { ok: false, error: 'Unauthorized' };
    }

    const result = await this.messagesService.updateReceipt(auth.userId, auth.deviceId, dto);
    this.emitReceiptUpdate(result.senderId, result.receipt);

    return { ok: true, receipt: result.receipt };
  }

  @SubscribeMessage('sync:request')
  async handleSyncRequest(
    @ConnectedSocket() client: Socket,
    @MessageBody() query: SyncQueryDto,
  ) {
    const auth = client.data.auth as SocketAuthData | undefined;
    if (!auth) {
      return { ok: false, error: 'Unauthorized' };
    }

    const delta = await this.messagesService.syncDelta(auth.userId, query.since, query.limit);
    return { ok: true, ...delta };
  }

  async dispatchEncryptedMessage(message: {
    id: string;
    conversationId: string;
    senderId: string;
    recipientId: string;
    senderDeviceId: string;
  }): Promise<void> {
    if (this.server) {
      // Deliver to all online devices of the recipient
      this.server.to(this.userRoom(message.recipientId)).emit('message:deliver', message);
      // Mirror to sender's other registered devices for multi-device sync
      this.server.to(this.userRoom(message.senderId)).emit('message:sync', message);
    }

    const recipientSockets = await this.redisService.getOnlineSocketIds(message.recipientId);
    const localRoomSize =
      this.server?.sockets?.adapter?.rooms?.get(this.userRoom(message.recipientId))?.size ?? 0;

    if (recipientSockets.length === 0 && localRoomSize === 0) {
      await this.fcmService.notifyNewEncryptedMessage({
        recipientUserId: message.recipientId,
        messageId: message.id,
        conversationId: message.conversationId,
        senderId: message.senderId,
      });
    }
  }

  emitReceiptUpdate(senderId: string, receipt: unknown): void {
    if (this.server) {
      this.server.to(this.userRoom(senderId)).emit('receipt:updated', receipt);
    }
  }

  private extractToken(client: Socket): string | null {
    const authToken = client.handshake.auth?.token;
    if (typeof authToken === 'string' && authToken.trim().length > 0) {
      return authToken.replace(/^Bearer\s+/i, '').trim();
    }

    const header = client.handshake.headers.authorization;
    if (typeof header === 'string' && header.startsWith('Bearer ')) {
      return header.slice(7).trim();
    }

    return null;
  }

  private userRoom(userId: string): string {
    return `user:${userId}`;
  }

  private deviceRoom(deviceId: string): string {
    return `device:${deviceId}`;
  }
}
