import { IsNotEmpty, IsOptional, IsString, Matches, MaxLength } from 'class-validator';

export class LoginDto {
  /// Email address or username (with or without leading '@')
  @IsString()
  @IsNotEmpty()
  identifier: string;

  @IsString()
  @IsNotEmpty()
  password: string;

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

  @IsOptional()
  @IsString()
  fcmToken?: string;
}
