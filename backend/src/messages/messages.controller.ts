import {
  Body,
  Controller,
  forwardRef,
  Get,
  Inject,
  Param,
  Post,
  Query,
  UseGuards,
} from '@nestjs/common';
import { CurrentUser } from '../auth/decorators/current-user.decorator';
import { JwtAuthGuard } from '../auth/guards/jwt-auth.guard';
import { AuthenticatedUser } from '../auth/interfaces/jwt-payload.interface';
import { MessagingGateway } from '../realtime/messaging.gateway';
import { AckQueueDto, UpdateReceiptDto } from './dto/receipt-update.dto';
import { SendMessageDto } from './dto/send-message.dto';
import { SyncQueryDto } from './dto/sync-query.dto';
import { MessagesService } from './messages.service';

@Controller('messages')
@UseGuards(JwtAuthGuard)
export class MessagesController {
  constructor(
    private readonly messagesService: MessagesService,
    @Inject(forwardRef(() => MessagingGateway))
    private readonly messagingGateway: MessagingGateway,
  ) {}

  @Post()
  async sendMessage(@CurrentUser() user: AuthenticatedUser, @Body() dto: SendMessageDto) {
    const result = await this.messagesService.sendMessage(user.userId, user.deviceId, dto);
    if (!result.duplicate) {
      await this.messagingGateway.dispatchEncryptedMessage(result.message);
    }
    return result;
  }

  @Get('conversations')
  getConversations(@CurrentUser() user: AuthenticatedUser) {
    return this.messagesService.getConversations(user.userId);
  }

  @Get('conversations/:conversationId')
  getConversationMessages(
    @CurrentUser() user: AuthenticatedUser,
    @Param('conversationId') conversationId: string,
    @Query('limit') limit?: string,
    @Query('before') before?: string,
  ) {
    const parsedLimit = limit ? parseInt(limit, 10) : 50;
    return this.messagesService.getConversationMessages(
      user.userId,
      conversationId,
      Number.isNaN(parsedLimit) ? 50 : parsedLimit,
      before,
    );
  }

  @Post('receipts')
  async updateReceipt(@CurrentUser() user: AuthenticatedUser, @Body() dto: UpdateReceiptDto) {
    const result = await this.messagesService.updateReceipt(user.userId, user.deviceId, dto);
    this.messagingGateway.emitReceiptUpdate(result.senderId, result.receipt);
    return result.receipt;
  }

  @Get('offline-queue')
  getPendingOfflineQueue(@CurrentUser() user: AuthenticatedUser) {
    return this.messagesService.getPendingOfflineQueue(user.userId);
  }

  @Post('offline-queue/ack')
  ackOfflineQueue(@CurrentUser() user: AuthenticatedUser, @Body() dto: AckQueueDto) {
    return this.messagesService.ackOfflineQueueItems(user.userId, user.deviceId, dto.messageIds);
  }

  @Get('sync')
  syncDelta(@CurrentUser() user: AuthenticatedUser, @Query() query: SyncQueryDto) {
    return this.messagesService.syncDelta(user.userId, query.since, query.limit);
  }
}
