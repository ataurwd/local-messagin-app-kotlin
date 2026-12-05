import { Type } from 'class-transformer';
import {
  ArrayMaxSize,
  IsArray,
  IsInt,
  IsNotEmpty,
  IsOptional,
  IsString,
  Min,
  ValidateNested,
} from 'class-validator';

export class OneTimePreKeyDto {
  @IsString()
  @IsNotEmpty()
  keyId: string;

  @IsString()
  @IsNotEmpty()
  publicKey: string;
}

export class UploadPreKeyBundleDto {
  @IsString()
  @IsNotEmpty()
  signedPreKey: string;

  @IsString()
  @IsNotEmpty()
  signedPreKeySignature: string;

  @IsOptional()
  @IsArray()
  @ArrayMaxSize(100)
  @ValidateNested({ each: true })
  @Type(() => OneTimePreKeyDto)
  oneTimePreKeys?: OneTimePreKeyDto[];

  @IsOptional()
  @IsInt()
  @Min(1)
  keyVersion?: number;
}
