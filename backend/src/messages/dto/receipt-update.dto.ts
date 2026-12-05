import { ReceiptStatus } from '@prisma/client';
import { IsArray, IsEnum, IsUUID } from 'class-validator';

export class UpdateReceiptDto {
  @IsUUID()
  messageId: string;

  @IsEnum(ReceiptStatus)
  status: ReceiptStatus;
}

export class AckQueueDto {
  @IsArray()
  @IsUUID('all', { each: true })
  messageIds: string[];
}
