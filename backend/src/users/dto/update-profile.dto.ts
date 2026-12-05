import { IsOptional, IsString, Matches, MaxLength } from 'class-validator';

export class UpdateProfileDto {
  @IsOptional()
  @IsString()
  @MaxLength(80)
  displayName?: string;

  @IsOptional()
  @IsString()
  @Matches(/^@?[a-zA-Z0-9_]{3,32}$/, {
    message: 'username must be 3-32 alphanumeric or underscore characters',
  })
  username?: string;
}
