import { IsNotEmpty, IsOptional, IsString, Matches, MaxLength } from 'class-validator';

export class GoogleAuthDto {
  @IsString()
  @IsNotEmpty()
  idToken: string;

  @IsString()
  @IsNotEmpty()
  @Matches(/^usr_[a-zA-Z0-9_-]{6,64}$/)
  userId: string;

  @IsString()
  @IsNotEmpty()
  @Matches(/^dev_[a-zA-Z0-9_-]{4,64}$/)
  deviceId: string;

  @IsString()
  @IsNotEmpty()
  @MaxLength(100)
  deviceName: string;

  @IsString()
  @IsNotEmpty()
  @MaxLength(80)
  displayName: string;

  @IsString()
  @IsNotEmpty()
  identityPublicKey: string;

  @IsString()
  @IsNotEmpty()
  signingPublicKey: string;

  @IsString()
  @IsNotEmpty()
  keyFingerprint: string;

  @IsOptional()
  @IsString()
  fcmToken?: string;
}
