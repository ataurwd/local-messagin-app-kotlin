import { forwardRef, Module } from '@nestjs/common';
import { AuthModule } from '../auth/auth.module';
import { MessagesModule } from '../messages/messages.module';
import { MessagingGateway } from './messaging.gateway';

@Module({
  imports: [AuthModule, forwardRef(() => MessagesModule)],
  providers: [MessagingGateway],
  exports: [MessagingGateway],
})
export class RealtimeModule {}
