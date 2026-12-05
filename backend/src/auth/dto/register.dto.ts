import {
  IsEmail,
  IsNotEmpty,
  IsOptional,
  IsString,
  Matches,
  MaxLength,
  MinLength,
} from 'class-validator';

export class RegisterDto {
  @IsString()
  @IsNotEmpty()
  @Matches(/^usr_[a-zA-Z0-9_-]{6,64}$/, {
    message: 'userId must follow the permanent local identity format (usr_...)',
  })
  userId: string;

  @IsString()
  @IsNotEmpty()
  @Matches(/^dev_[a-zA-Z0-9_-]{4,64}$/, {
    message: 'deviceId must follow the device identity format (dev_...)',
  })
  deviceId: string;

  @IsString()
  @IsNotEmpty()
  @MaxLength(100)
  deviceName: string;

  @IsString()
  @IsNotEmpty()
  @MaxLength(80)
  displayName: string;

  @IsOptional()
  @IsString()
  @Matches(/^@?[a-zA-Z0-9_]{3,32}$/, {
    message: 'username must be 3-32 alphanumeric or underscore characters',
  })
  username?: string;

  @IsOptional()
  @IsEmail()
  email?: string;

  @IsString()
  @MinLength(8)
  @MaxLength(128)
  password: string;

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
