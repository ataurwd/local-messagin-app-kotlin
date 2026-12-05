import { IsISO8601, IsNotEmpty, IsOptional, IsString, IsUUID } from 'class-validator';

export class SendMessageDto {
  /// Globally unique UUID generated on client for idempotent delivery
  @IsUUID()
  messageId: string;

  @IsString()
  @IsNotEmpty()
  conversationId: string;

  @IsString()
  @IsNotEmpty()
  recipientId: string;

  /// Base64 AES-256-GCM ciphertext — backend never receives plaintext
  @IsString()
  @IsNotEmpty()
  encryptedPayload: string;

  /// Base64 96-bit AES-GCM IV
  @IsString()
  @IsNotEmpty()
  nonce: string;

  /// Base64/JSON ephemeral key & ratchet sequence header
  @IsString()
  @IsNotEmpty()
  ratchetHeader: string;

  /// Base64 Ed25519 signature over immutable metadata + ciphertext hash
  @IsString()
  @IsNotEmpty()
  signature: string;

  @IsOptional()
  @IsISO8601()
  clientCreatedAt?: string;
}
